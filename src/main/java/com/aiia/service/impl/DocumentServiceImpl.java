package com.aiia.service.impl;

import com.aiia.constant.PromptTemplates;
import com.aiia.dto.AnalyzeJdVO;
import com.aiia.dto.AnalyzeResumeVO;
import com.aiia.dto.DocumentProcessMessage;
import com.aiia.dto.DocumentVO;
import com.aiia.entity.Chunk;
import com.aiia.entity.Document;
import com.aiia.exception.BusinessException;
import com.aiia.mapper.ChunkMapper;
import com.aiia.mapper.DocumentMapper;
import com.aiia.mapper.ResumeAnalysisMapper;
import com.aiia.entity.ResumeAnalysis;
import com.aiia.response.ResultCode;
import com.aiia.service.AiInvoker;
import com.aiia.service.DocumentService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.type.TypeReference;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.io.FilenameUtils;
import org.springframework.ai.document.DocumentReader;
import org.springframework.ai.reader.markdown.MarkdownDocumentReader;
import org.springframework.ai.reader.pdf.ParagraphPdfDocumentReader;
import org.springframework.ai.reader.pdf.config.PdfDocumentReaderConfig;
import org.springframework.ai.reader.tika.TikaDocumentReader;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class DocumentServiceImpl implements DocumentService {

    private final DocumentMapper documentMapper;
    private final ChunkMapper chunkMapper;
    private final ResumeAnalysisMapper resumeAnalysisMapper;
    private final VectorStore vectorStore;
    private final AiInvoker aiInvoker;
    private final RabbitTemplate rabbitTemplate;
    private final ObjectMapper objectMapper;

    @Value("${app.upload.dir:./uploads}")
    private String uploadDir;

    private static final int CHUNK_SIZE = 800;
    private static final int MIN_CHUNK_SIZE_CHARS = 80;
    private static final int MIN_CHUNK_LENGTH_TO_EMBED = 5;

    // ==================== 文件上传（同步：保存文件+写DB后立即返回） ====================

    @Override
    public DocumentVO uploadDocument(MultipartFile file, Long userId, String title) {
        if (file.isEmpty()) throw new BusinessException(ResultCode.PARAM_ERROR, "上传文件不能为空");

        String originalFilename = file.getOriginalFilename();
        String extension = FilenameUtils.getExtension(originalFilename).toLowerCase();
        String storedFilename = UUID.randomUUID() + "_" + originalFilename;
        Path uploadPath = Paths.get(uploadDir).toAbsolutePath().normalize();

        try { Files.createDirectories(uploadPath); }
        catch (IOException e) { throw new BusinessException(ResultCode.SYSTEM_ERROR, "创建上传目录失败"); }

        Path targetPath = uploadPath.resolve(storedFilename).normalize();
        if (!targetPath.startsWith(uploadPath)) throw new BusinessException(ResultCode.PARAM_ERROR, "非法路径");

        try { file.transferTo(targetPath.toFile()); }
        catch (IOException e) { throw new BusinessException(ResultCode.SYSTEM_ERROR, "文件保存失败"); }

        return enqueueProcess(targetPath.toString(), originalFilename, extension, file.getSize(), userId, title);
    }

    // ==================== 文本粘贴（同步：保存文件+写DB后立即返回） ====================

    @Override
    public DocumentVO createTextDocument(String title, String content, Long userId) {
        String storedFilename = UUID.randomUUID() + "_" + title.replaceAll("[^a-zA-Z0-9\\u4e00-\\u9fa5]", "_") + ".txt";
        Path uploadPath = Paths.get(uploadDir).toAbsolutePath().normalize();

        try { Files.createDirectories(uploadPath); }
        catch (IOException e) { throw new BusinessException(ResultCode.SYSTEM_ERROR, "创建上传目录失败"); }

        Path targetPath = uploadPath.resolve(storedFilename).normalize();
        try {
            Files.writeString(targetPath, content != null ? content : "", StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new BusinessException(ResultCode.SYSTEM_ERROR, "文本保存失败");
        }

        long fileSize = content != null ? content.getBytes(StandardCharsets.UTF_8).length : 0;
        return enqueueProcess(targetPath.toString(), storedFilename, "txt", fileSize, userId, title);
    }

    /**
     * 插入DB记录 → 发送MQ消息 → 立即返回（消费者异步处理后续步骤）
     */
    private DocumentVO enqueueProcess(String filePath, String fileName, String fileType,
                                      long fileSize, Long userId, String title) {
        Document document = new Document();
        document.setUserId(userId);
        document.setTitle(StringUtils.hasText(title) ? title : fileName);
        document.setFileName(fileName);
        document.setFileType(fileType);
        document.setFileSize(fileSize);
        document.setFilePath(filePath);
        document.setStatus(1);  // 处理中
        document.setChunkCount(0);
        documentMapper.insert(document);
        Long documentId = document.getId();

        log.info("文档记录已创建，投递处理消息: id={}, name={}", documentId, fileName);

        try {
            DocumentProcessMessage msg = DocumentProcessMessage.builder()
                    .documentId(documentId)
                    .filePath(filePath)
                    .fileName(fileName)
                    .fileType(fileType)
                    .fileSize(fileSize)
                    .userId(userId)
                    .title(title)
                    .build();
            rabbitTemplate.convertAndSend(
                    com.aiia.config.RabbitMQConfig.EXCHANGE,
                    com.aiia.config.RabbitMQConfig.ROUTING_KEY,
                    msg
            );
        } catch (Exception e) {
            log.error("投递文档处理消息失败: id={}", documentId, e);
            markFailed(document, "消息投递失败: " + e.getMessage());
            throw new BusinessException(ResultCode.SYSTEM_ERROR, "文档处理队列异常");
        }

        return toVO(document);
    }

    // ==================== 异步处理管道（由MQ消费者调用） ====================

    @Override
    public void processDocumentContent(DocumentProcessMessage msg) {
        Long documentId = msg.getDocumentId();
        String filePath = msg.getFilePath();
        String fileName = msg.getFileName();
        String fileType = msg.getFileType();

        Document document = documentMapper.selectById(documentId);
        if (document == null) {
            log.error("文档不存在: id={}", documentId);
            return;
        }

        log.info("开始异步处理文档: id={}, name={}", documentId, fileName);

        try {
            List<org.springframework.ai.document.Document> documents = readDocuments(filePath, fileType);
            int totalChars = documents.stream().filter(d -> d.getText() != null).mapToInt(d -> d.getText().length()).sum();
            log.info("文档读取: id={}, 段落数={}, 总字符数={}", documentId, documents.size(), totalChars);

            if (documents.isEmpty() || totalChars < 10) {
                throw new BusinessException(ResultCode.DOCUMENT_READ_ERROR, "无法从文件中提取文本，请确认文件不是扫描图片或加密PDF");
            }

            TokenTextSplitter splitter = TokenTextSplitter.builder()
                    .withChunkSize(CHUNK_SIZE).withMinChunkSizeChars(MIN_CHUNK_SIZE_CHARS)
                    .withMinChunkLengthToEmbed(MIN_CHUNK_LENGTH_TO_EMBED).withKeepSeparator(true).build();
            List<org.springframework.ai.document.Document> chunks = splitter.apply(documents);

            log.info("切片结果: id={}, 切片数={}", documentId, chunks.size());

            if (chunks.isEmpty()) {
                log.warn("切片为空，降低 minChunkSize 回退重试: id={}", documentId);
                TokenTextSplitter fallback = TokenTextSplitter.builder()
                        .withChunkSize(CHUNK_SIZE).withMinChunkSizeChars(10)
                        .withMinChunkLengthToEmbed(2).withKeepSeparator(true).build();
                chunks = fallback.apply(documents);
                log.info("回退切片结果: id={}, 切片数={}", documentId, chunks.size());
            }
            if (chunks.isEmpty()) throw new BusinessException(ResultCode.DOCUMENT_READ_ERROR,
                    "文档内容为空，请确认文件包含可读文本（非扫描件/图片PDF）");

            List<Chunk> chunkRecords = new ArrayList<>();
            for (int i = 0; i < chunks.size(); i++) {
                org.springframework.ai.document.Document c = chunks.get(i);
                String vectorId = documentId + "_" + i;
                c = c.mutate().id(vectorId).build();
                c.getMetadata().put("document_id", documentId);
                c.getMetadata().put("chunk_index", i);
                c.getMetadata().put("file_name", fileName);
                chunks.set(i, c);

                String text = c.getText();
                Chunk cr = new Chunk();
                cr.setDocumentId(documentId);
                cr.setChunkIndex(i);
                cr.setContent(text);
                cr.setChunkAbstract(text != null && text.length() > 150 ? text.substring(0, 150) + "..." : text);
                cr.setVectorId(vectorId);
                chunkRecords.add(cr);
            }

            vectorStore.add(chunks);
            log.info("向量写入: id={}, count={}", documentId, chunks.size());

            for (Chunk cr : chunkRecords) chunkMapper.insert(cr);

            document.setStatus(2);
            document.setChunkCount(chunks.size());
            documentMapper.updateById(document);

        } catch (BusinessException e) {
            markFailed(document, e.getMessage()); throw e;
        } catch (Exception e) {
            log.error("文档处理失败: id={}", documentId, e);
            markFailed(document, "处理异常: " + e.getMessage());
            throw new BusinessException(ResultCode.DOCUMENT_READ_ERROR, "文档处理失败");
        }
    }

    // ==================== 查询 / 删除 ====================

    @Override
    public Page<DocumentVO> listDocuments(int page, int size, Long userId) {
        Page<Document> pageParam = new Page<>(page, size);
        Page<Document> result = documentMapper.selectPage(pageParam,
                new LambdaQueryWrapper<Document>().eq(Document::getUserId, userId)
                        .orderByDesc(Document::getCreatedTime));
        Page<DocumentVO> voPage = new Page<>(page, size, result.getTotal());
        voPage.setRecords(result.getRecords().stream().map(this::toVO).collect(Collectors.toList()));
        return voPage;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteDocument(Long id, Long userId) {
        Document document = documentMapper.selectById(id);
        if (document == null) throw new BusinessException(ResultCode.NOT_FOUND, "文档不存在");
        if (!document.getUserId().equals(userId)) throw new BusinessException(ResultCode.PARAM_ERROR, "无权删除");

        List<Chunk> chunks = chunkMapper.selectList(
                new LambdaQueryWrapper<Chunk>().eq(Chunk::getDocumentId, id));
        List<String> vectorIds = chunks.stream().map(Chunk::getVectorId).collect(Collectors.toList());

        if (!vectorIds.isEmpty()) {
            try { vectorStore.delete(vectorIds); }
            catch (Exception e) { throw new BusinessException(ResultCode.MILVUS_ERROR, "向量删除失败"); }
        }
        chunkMapper.delete(new LambdaQueryWrapper<Chunk>().eq(Chunk::getDocumentId, id));
        documentMapper.deleteById(id);
        try { Files.deleteIfExists(Paths.get(document.getFilePath())); }
        catch (IOException e) { log.warn("文件删除失败: {}", document.getFilePath()); }
    }

    // ==================== AI 解析 JD ====================

    @Override
    public AnalyzeJdVO analyzeJd(String jdContent) {
        String prompt = PromptTemplates.JD_ANALYZE_PROMPT.formatted(jdContent);

        try {
            String response = aiInvoker.call(prompt, "analyzeJd");
            JsonNode node = objectMapper.readTree(extractJson(response));
            return AnalyzeJdVO.builder()
                    .jobTitle(node.has("jobTitle") ? node.get("jobTitle").asText() : "")
                    .responsibilities(readList(node, "responsibilities"))
                    .techRequirements(readList(node, "techRequirements"))
                    .experienceRequirements(readList(node, "experienceRequirements"))
                    .softSkills(readList(node, "softSkills"))
                    .build();
        } catch (Exception e) {
            log.error("JD解析失败", e);
            throw new BusinessException(ResultCode.LLM_ERROR, "JD解析失败: " + e.getMessage());
        }
    }

    // ==================== AI 解析简历（带缓存持久化） ====================

    @Override
    public AnalyzeResumeVO analyzeResume(Long documentId, Long userId) {
        Document doc = documentMapper.selectById(documentId);
        if (doc == null || !doc.getUserId().equals(userId))
            throw new BusinessException(ResultCode.NOT_FOUND, "文档不存在");

        // 1. 检查缓存：如已解析过，直接返回
        ResumeAnalysis cached = resumeAnalysisMapper.selectOne(
                new LambdaQueryWrapper<ResumeAnalysis>()
                        .eq(ResumeAnalysis::getDocumentId, documentId));
        if (cached != null) {
            try {
                AnalyzeResumeVO vo = buildFromCache(cached);
                log.info("简历解析命中缓存: documentId={}", documentId);
                return vo;
            } catch (Exception e) {
                log.warn("缓存反序列化失败，将重新调用LLM: documentId={}", documentId, e);
            }
        }

        // 2. 拼接所有切片内容
        List<Chunk> chunks = chunkMapper.selectList(
                new LambdaQueryWrapper<Chunk>().eq(Chunk::getDocumentId, documentId)
                        .orderByAsc(Chunk::getChunkIndex));
        if (chunks.isEmpty()) throw new BusinessException(ResultCode.PARAM_ERROR, "文档未处理完成");

        String fullText = chunks.stream().map(Chunk::getContent).collect(Collectors.joining("\n"));
        String prompt = PromptTemplates.RESUME_ANALYZE_PROMPT
                .formatted(fullText.length() > 8000 ? fullText.substring(0, 8000) : fullText);

        // 3. LLM 解析
        try {
            String response = aiInvoker.call(prompt, "analyzeResume");
            JsonNode node = objectMapper.readTree(extractJson(response));

            String name = node.has("name") ? node.get("name").asText() : "";
            String email = node.has("email") ? node.get("email").asText() : "";
            String phone = node.has("phone") ? node.get("phone").asText() : "";
            String education = node.has("education") ? node.get("education").asText() : "";
            List<String> skills = readList(node, "skills");
            List<AnalyzeResumeVO.WorkExperience> experiences = readExperiences(node);
            List<AnalyzeResumeVO.ProjectExperience> projects = readProjects(node);

            // 4. 持久化缓存
            ResumeAnalysis ra = cached != null ? cached : new ResumeAnalysis();
            ra.setDocumentId(documentId);
            ra.setName(name);
            ra.setEmail(email);
            ra.setPhone(phone);
            ra.setEducation(education);
            try {
                ra.setSkills(objectMapper.writeValueAsString(skills));
                ra.setExperiences(objectMapper.writeValueAsString(experiences));
                ra.setProjects(objectMapper.writeValueAsString(projects));
            } catch (Exception ex) {
                log.warn("简历解析结果序列化失败", ex);
                ra.setSkills("[]");
                ra.setExperiences("[]");
                ra.setProjects("[]");
            }

            if (cached != null) {
                resumeAnalysisMapper.updateById(ra);
            } else {
                resumeAnalysisMapper.insert(ra);
            }

            AnalyzeResumeVO vo = AnalyzeResumeVO.builder()
                    .name(name).email(email).phone(phone).education(education)
                    .skills(skills).experiences(experiences).projects(projects)
                    .build();
            vo.setCreatedTime(ra.getCreatedTime());
            log.info("简历解析完成并缓存: documentId={}", documentId);
            return vo;

        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("简历解析失败", e);
            throw new BusinessException(ResultCode.LLM_ERROR, "简历解析失败: " + e.getMessage());
        }
    }

    /** 从缓存表反序列化为 VO */
    private AnalyzeResumeVO buildFromCache(ResumeAnalysis ra) throws Exception {
        List<String> skills = ra.getSkills() != null && !ra.getSkills().isBlank()
                ? objectMapper.readValue(ra.getSkills(), new TypeReference<List<String>>() {})
                : List.of();
        List<AnalyzeResumeVO.WorkExperience> experiences = ra.getExperiences() != null && !ra.getExperiences().isBlank()
                ? objectMapper.readValue(ra.getExperiences(), new TypeReference<List<AnalyzeResumeVO.WorkExperience>>() {})
                : List.of();
        List<AnalyzeResumeVO.ProjectExperience> projects = ra.getProjects() != null && !ra.getProjects().isBlank()
                ? objectMapper.readValue(ra.getProjects(), new TypeReference<List<AnalyzeResumeVO.ProjectExperience>>() {})
                : List.of();

        AnalyzeResumeVO vo = AnalyzeResumeVO.builder()
                .name(ra.getName()).email(ra.getEmail()).phone(ra.getPhone())
                .education(ra.getEducation()).skills(skills)
                .experiences(experiences).projects(projects)
                .build();
        vo.setCreatedTime(ra.getCreatedTime());
        return vo;
    }

    // ==================== 私有工具方法 ====================

    private List<org.springframework.ai.document.Document> readDocuments(String filePath, String ext) {
        if ("pdf".equals(ext)) {
            // 先尝试 PDF 段落阅读器
            try {
                ParagraphPdfDocumentReader pdfReader = new ParagraphPdfDocumentReader(
                        new FileSystemResource(filePath),
                        PdfDocumentReaderConfig.builder().withPageTopMargin(0).withPageBottomMargin(0).build());
                List<org.springframework.ai.document.Document> docs = pdfReader.get();
                long totalChars = docs.stream().filter(d -> d.getText() != null).mapToLong(d -> d.getText().length()).sum();
                if (totalChars > 50) {
                    log.info("PDF段落阅读器成功: 段落数={}, 总字符数={}", docs.size(), totalChars);
                    return docs;
                }
                log.warn("PDF段落阅读器提取文本量过少({}字符)，回退Tika", totalChars);
            } catch (Exception e) {
                log.warn("PDF段落阅读器异常，回退Tika: {}", e.getMessage());
            }
            // 回退到 Tika（兼容性更好，支持多种编码/布局）
            log.info("使用Tika解析PDF: {}", filePath);
            return new TikaDocumentReader(new FileSystemResource(filePath)).get();
        }
        DocumentReader reader = switch (ext) {
            case "md" -> new MarkdownDocumentReader(filePath);
            default -> new TikaDocumentReader(new FileSystemResource(filePath));
        };
        return reader.get();
    }

    private void markFailed(Document doc, String reason) {
        doc.setStatus(3);
        documentMapper.updateById(doc);
        log.warn("文档处理失败: id={}, name={}, reason={}", doc.getId(), doc.getFileName(), reason);
    }

    private DocumentVO toVO(Document doc) {
        return DocumentVO.builder().id(doc.getId()).userId(doc.getUserId()).title(doc.getTitle())
                .fileName(doc.getFileName()).fileType(doc.getFileType()).fileSize(doc.getFileSize())
                .status(doc.getStatus()).chunkCount(doc.getChunkCount()).createdTime(doc.getCreatedTime()).build();
    }

    // JSON 解析辅助

    private String extractJson(String text) {
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        return start >= 0 && end > start ? text.substring(start, end + 1) : text;
    }

    private List<String> readList(JsonNode node, String field) {
        List<String> list = new ArrayList<>();
        if (node.has(field) && node.get(field).isArray())
            node.get(field).forEach(item -> list.add(item.asText()));
        return list;
    }

    private List<AnalyzeResumeVO.WorkExperience> readExperiences(JsonNode node) {
        List<AnalyzeResumeVO.WorkExperience> list = new ArrayList<>();
        if (node.has("experiences") && node.get("experiences").isArray())
            for (JsonNode n : node.get("experiences"))
                list.add(AnalyzeResumeVO.WorkExperience.builder()
                        .company(n.has("company") ? n.get("company").asText() : "")
                        .position(n.has("position") ? n.get("position").asText() : "")
                        .duration(n.has("duration") ? n.get("duration").asText() : "")
                        .description(n.has("description") ? n.get("description").asText() : "")
                        .build());
        return list;
    }

    private List<AnalyzeResumeVO.ProjectExperience> readProjects(JsonNode node) {
        List<AnalyzeResumeVO.ProjectExperience> list = new ArrayList<>();
        if (node.has("projects") && node.get("projects").isArray())
            for (JsonNode n : node.get("projects"))
                list.add(AnalyzeResumeVO.ProjectExperience.builder()
                        .name(n.has("name") ? n.get("name").asText() : "")
                        .role(n.has("role") ? n.get("role").asText() : "")
                        .description(n.has("description") ? n.get("description").asText() : "")
                        .build());
        return list;
    }
}
