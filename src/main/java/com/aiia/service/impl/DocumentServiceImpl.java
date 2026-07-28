package com.aiia.service.impl;

import com.aiia.config.RabbitMQConfig;
import com.aiia.vo.AnalyzeResumeVO;
import com.aiia.dto.DocumentProcessMessage;
import com.aiia.vo.DocumentVO;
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
import com.aiia.service.PromptTemplateService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.aiia.utils.JsonParseUtils;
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
    private final PromptTemplateService promptTemplateService;
    private final RabbitTemplate rabbitTemplate;
    private final ObjectMapper objectMapper;

    @Value("${app.upload.dir:./uploads}")
    private String uploadDir;

    private static final int CHUNK_SIZE = com.aiia.utils.ChunkConstants.CHUNK_SIZE;
    private static final int MIN_CHUNK_SIZE_CHARS = com.aiia.utils.ChunkConstants.MIN_CHUNK_SIZE_CHARS;
    private static final int MIN_CHUNK_LENGTH_TO_EMBED = com.aiia.utils.ChunkConstants.MIN_CHUNK_LENGTH_TO_EMBED;

    /** 文档类型：简历 */
    public static final String DOCUMENT_TYPE_RESUME = "RESUME";

    /** 允许上传的文件扩展名白名单 */
    private static final Set<String> ALLOWED_EXTENSIONS = Set.of(
            "pdf", "md", "txt", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "csv"
    );

    /** 应用层文件大小限制（二次防线，低于 multipart 的 50MB） */
    private static final long MAX_FILE_SIZE_BYTES = 20 * 1024 * 1024; // 20MB

    /**
     * 上传文档（简历/JD）
     * 采用同步保存 + 异步处理的设计模式：
     * 1. 同步阶段：验证文件 → 保存到本地 → 写入数据库 → 发送MQ消息 → 立即返回
     * 2. 异步阶段：MQ消费者处理文档（读取、切片、向量化、AI解析）
     * @param file 上传的文件（支持PDF/MD/TXT等格式）
     * @param userId 当前用户ID
     * @param title 文档标题（可选，默认使用文件名）
     * @return 文档VO对象（包含文档ID、状态等信息）
     */
    @Override
    public DocumentVO uploadDocument(MultipartFile file, Long userId, String title) {
        // 1. 参数校验：检查文件是否为空
        if (file.isEmpty()) throw new BusinessException(ResultCode.PARAM_ERROR, "上传文件不能为空");

        // 2. 文件大小校验（应用层二次防线，低于 multipart 的 50MB）
        if (file.getSize() > MAX_FILE_SIZE_BYTES) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "文件大小不能超过 20MB");
        }

        // 3. 提取并校验原始文件名
        String originalFilename = file.getOriginalFilename();
        if (originalFilename == null || originalFilename.isBlank()) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "文件名不能为空");
        }

        // 4. 清洗文件名（去除路径分隔符和 Windows 非法字符）
        String safeFilename = originalFilename
                .replaceAll("[\\\\/:*?\"<>|]", "_")
                .replaceAll("^[.]+", "_")
                .replaceAll("\\s+", "_")
                .trim();

        // 5. 提取扩展名并校验白名单
        String extension = FilenameUtils.getExtension(safeFilename).toLowerCase();
        if (!ALLOWED_EXTENSIONS.contains(extension)) {
            throw new BusinessException(ResultCode.FILE_TYPE_UNSUPPORTED,
                    "不支持的文件类型: ." + extension + "，仅支持: " + ALLOWED_EXTENSIONS);
        }

        // 6. 生成唯一存储文件名：UUID + 清洗后的文件名（防止文件名冲突 + 路径遍历）
        String storedFilename = UUID.randomUUID() + "_" + safeFilename;

        // 7. 构建上传目录的绝对路径并标准化
        Path uploadPath = Paths.get(uploadDir).toAbsolutePath().normalize();
        try { Files.createDirectories(uploadPath); }
        catch (IOException e) { throw new BusinessException(ResultCode.SYSTEM_ERROR, "创建上传目录失败"); }

        // 8. 构建目标文件路径并进行路径遍历防御
        Path targetPath = uploadPath.resolve(storedFilename).normalize();
        if (!targetPath.startsWith(uploadPath)) throw new BusinessException(ResultCode.PARAM_ERROR, "非法文件路径");

        // 9. 保存文件到本地磁盘
        try { file.transferTo(targetPath.toFile()); }
        catch (IOException e) { throw new BusinessException(ResultCode.SYSTEM_ERROR, "文件保存失败"); }

        // 10. 将文档处理任务投递到MQ队列，异步处理
        return enqueueProcess(targetPath.toString(), safeFilename, extension, file.getSize(), userId, title);
    }

    /**
     * 创建文本文档（文本粘贴方式）
     * 同步流程：将用户输入的文本内容直接保存为 .txt 文件，然后投递到MQ队列异步处理
     * @param title   文档标题
     * @param content 文本内容
     * @param userId  用户ID
     * @return 文档VO对象（包含文档基本信息）
     * @throws BusinessException 当目录创建失败或文件写入失败时抛出
     */
    @Override
    public DocumentVO createTextDocument(String title, String content, Long userId) {
        // 1. 生成存储文件名：UUID前缀避免重复 + 清理特殊字符的标题 + .txt后缀
        String storedFilename = UUID.randomUUID() + "_" + title.replaceAll("[^a-zA-Z0-9\\u4e00-\\u9fa5]", "_") + ".txt";
        // 2. 获取上传目录的绝对路径并规范化
        Path uploadPath = Paths.get(uploadDir).toAbsolutePath().normalize();
        // 3. 创建上传目录（如果不存在则递归创建）
        try { Files.createDirectories(uploadPath); }
        catch (IOException e) { throw new BusinessException(ResultCode.SYSTEM_ERROR, "创建上传目录失败"); }
        // 4. 构建目标文件路径并规范化
        Path targetPath = uploadPath.resolve(storedFilename).normalize();
        // 5. 将文本内容写入文件（UTF-8编码，空内容时写入空字符串）
        try {
            Files.writeString(targetPath, content != null ? content : "", StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new BusinessException(ResultCode.SYSTEM_ERROR, "文本保存失败");
        }
        // 6. 计算文件大小（UTF-8编码下的字节长度）
        long fileSize = content != null ? content.getBytes(StandardCharsets.UTF_8).length : 0;
        // 7. 将文档处理任务投递到MQ队列，异步处理
        return enqueueProcess(targetPath.toString(), storedFilename, "txt", fileSize, userId, title);
    }

    /**
     * 将文档处理任务投递到MQ队列（异步处理入口）
     * 核心流程：插入DB记录 → 发送MQ消息 → 立即返回
     * 设计目的：快速响应用户，避免长时间等待文档处理完成
     * @param filePath 文件在本地磁盘的存储路径
     * @param fileName 原始文件名
     * @param fileType 文件扩展名（如 pdf、md、txt）
     * @param fileSize 文件大小（字节）
     * @param userId 上传用户ID
     * @param title 文档标题（可选，为空时使用文件名）
     * @return 文档VO对象（包含文档ID、状态=处理中等信息）
     */
    private DocumentVO enqueueProcess(String filePath, String fileName, String fileType,
                                      long fileSize, Long userId, String title) {
        // 1. 构建文档实体对象
        Document document = new Document();
        document.setUserId(userId);
        document.setTitle(StringUtils.hasText(title) ? title : fileName);  // 标题优先使用传入值，否则使用文件名
        document.setFileName(fileName);
        document.setFileType(fileType);
        document.setDocumentType(DOCUMENT_TYPE_RESUME);
        document.setFileSize(fileSize);
        document.setFilePath(filePath);
        document.setStatus(1);  // 状态码：1=处理中
        document.setChunkCount(0);  // 初始切片数为0
        
        // 2. 插入数据库，创建文档记录
        documentMapper.insert(document);
        Long documentId = document.getId();  // 获取自增主键
        log.info("文档记录已创建，投递处理消息: id={}, name={}", documentId, fileName);

        // 3. 构建MQ消息并发送到RabbitMQ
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
            
            // 发送消息到交换机，由消费者异步处理
            rabbitTemplate.convertAndSend(
                    RabbitMQConfig.EXCHANGE,      // 交换机名称
                    RabbitMQConfig.ROUTING_KEY,   // 路由键
                    msg                           // 消息体（自动JSON序列化）
            );
        } catch (Exception e) {
            // 4. MQ发送失败处理：记录日志 + 标记文档失败 + 抛出异常
            log.error("投递文档处理消息失败: id={}", documentId, e);
            markFailed(document, "消息投递失败: " + e.getMessage());  // 更新DB状态为3（失败）
            throw new BusinessException(ResultCode.SYSTEM_ERROR, "文档处理队列异常");
        } 
        // 5. 立即返回文档信息给前端（此时状态仍为"处理中"）
        return toVO(document);
    }

    /**
     * 异步处理文档内容（由RabbitMQ消费者调用）
     * 核心流程：读取文档 → 文本切片 → 向量化存储 → 写入数据库 → 自动解析简历
     * @param msg 文档处理消息（包含文档ID、文件路径、类型等信息）
     */
    @Override
    public void processDocumentContent(DocumentProcessMessage msg) {
        Long documentId = msg.getDocumentId();
        String filePath = msg.getFilePath();
        String fileName = msg.getFileName();
        String fileType = msg.getFileType();

        // 1. 查询文档记录，验证文档是否存在
        Document document = documentMapper.selectById(documentId);
        if (document == null) {
            log.error("文档不存在: id={}", documentId);
            return;
        }
        log.info("开始异步处理文档: id={}, name={}", documentId, fileName);

        List<String> vectorIds = new ArrayList<>();
        try {
            // 2. 读取文档内容（根据文件类型选择对应的阅读器）
            List<org.springframework.ai.document.Document> documents = readDocuments(filePath, fileType);
            int totalChars = documents.stream().filter(d -> d.getText() != null).mapToInt(d -> d.getText().length()).sum();
            log.info("文档读取: id={}, 段落数={}, 总字符数={}", documentId, documents.size(), totalChars);
            // 3. 验论文档内容有效性（排除扫描件、加密PDF等无法提取文本的情况）
            if (documents.isEmpty() || totalChars < 10) {
                throw new BusinessException(ResultCode.DOCUMENT_READ_ERROR, "无法从文件中提取文本，请确认文件不是扫描图片或加密PDF");
            }
            // 4. 文本切片：将长文档分割成多个小块（每块约800 token）
            TokenTextSplitter splitter = TokenTextSplitter.builder()
                    .withChunkSize(CHUNK_SIZE)                    // 每个切片的目标 token 数
                    .withMinChunkSizeChars(MIN_CHUNK_SIZE_CHARS)  // 最小字符数限制
                    .withMinChunkLengthToEmbed(MIN_CHUNK_LENGTH_TO_EMBED)  // 最小嵌入长度
                    .withKeepSeparator(true)                     // 保留分隔符
                    .build();
            List<org.springframework.ai.document.Document> chunks = splitter.apply(documents);
            log.info("切片结果: id={}, 切片数={}", documentId, chunks.size());

            // 5. 回退策略：如果切片为空，降低最小字符数限制重试
            if (chunks.isEmpty()) {
                log.warn("切片为空，降低 minChunkSize 回退重试: id={}", documentId);
                TokenTextSplitter fallback = TokenTextSplitter.builder()
                        .withChunkSize(CHUNK_SIZE).withMinChunkSizeChars(10)
                        .withMinChunkLengthToEmbed(2).withKeepSeparator(true).build();
                chunks = fallback.apply(documents);
                log.info("回退切片结果: id={}, 切片数={}", documentId, chunks.size());
            }
            // 二次校验：如果仍然为空，抛出异常
            if (chunks.isEmpty()) throw new BusinessException(ResultCode.DOCUMENT_READ_ERROR,
                    "文档内容为空，请确认文件包含可读文本（非扫描件/图片PDF）");
            // 6. 为每个切片生成唯一ID和元数据，同时构建数据库记录
            List<Chunk> chunkRecords = new ArrayList<>();
            for (int i = 0; i < chunks.size(); i++) {
                org.springframework.ai.document.Document c = chunks.get(i);
                String vectorId = com.aiia.utils.ChunkConstants.buildVectorId(documentId, i);
                // 设置向量ID和元数据（用于后续检索过滤）
                c = c.mutate().id(vectorId).build();
                c.getMetadata().put("document_id", documentId);
                c.getMetadata().put("chunk_index", i);
                c.getMetadata().put("file_name", fileName);
                c.getMetadata().put("document_type", DOCUMENT_TYPE_RESUME);
                chunks.set(i, c);
                // 构建数据库记录
                String text = c.getText();
                Chunk cr = new Chunk();
                cr.setDocumentId(documentId);
                cr.setChunkIndex(i);
                cr.setContent(text);
                cr.setChunkAbstract(com.aiia.utils.TextUtils.truncate(text, 150));  // 生成150字摘要
                cr.setVectorId(vectorId);
                chunkRecords.add(cr);
                vectorIds.add(vectorId);
            }
            // 7. 写入向量数据库（自动调用Embedding模型将文本转换为向量）
            vectorStore.add(chunks);
            log.info("向量写入: id={}, count={}", documentId, chunks.size());
            // 8. 写入切片记录到数据库
            for (Chunk cr : chunkRecords) chunkMapper.insert(cr);
            // 9. 自动触发简历解析（在标记"完成"之前执行，避免用户看到"完成"后手动点击重复等待）
            try {
                analyzeResume(documentId, msg.getUserId());
                log.info("自动简历解析完成: documentId={}", documentId);
            } catch (Exception e) {
                log.warn("自动简历解析失败（不影响文档处理结果）: documentId={}, error={}", documentId, e.getMessage());
            }
            // 10. 更新文档状态为"完成"（状态码2）
            document.setStatus(2);
            document.setChunkCount(chunks.size());
            documentMapper.updateById(document);
        } catch (BusinessException e) {
            // 补偿清理：PGVector 已写入的向量（步骤7成功但后续MySQL写/解析失败时残留）
            cleanupPgVectorVectors(vectorIds, documentId);
            markFailed(document, e.getMessage()); throw e;
        } catch (Exception e) {
            // 系统异常：记录详细日志，标记失败并抛出
            log.error("文档处理失败: id={}", documentId, e);
            // 补偿清理：PGVector 已写入的向量
            cleanupPgVectorVectors(vectorIds, documentId);
            markFailed(document, "处理异常: " + e.getMessage());
            throw new BusinessException(ResultCode.DOCUMENT_READ_ERROR, "文档处理失败");
        }
    }

    /**
     * 重试失败的文档处理
     * 使用场景：文档处理失败（状态=3）后，用户手动触发重新处理
     * @param id 文档ID
     * @param userId 用户ID（用于权限校验）
     */
    @Override
    public void retryDocument(Long id, Long userId) {
        // 1. 查询文档并校验
        Document document = documentMapper.selectById(id);
        if (document == null) throw new BusinessException(ResultCode.NOT_FOUND, "文档不存在");
        if (!document.getUserId().equals(userId)) throw new BusinessException(ResultCode.PARAM_ERROR, "无权操作");
        if (document.getStatus() != 3) throw new BusinessException(ResultCode.PARAM_ERROR, "只有处理失败的文档才能重试");
        log.info("手动重试文档处理: id={}, name={}", id, document.getFileName());
        // 手动重试：重置计数器后执行清理+重投
        document.setRetryCount(0);
        autoRetry(document);
    }

    /**
     * 内部自动重试（不校验 userId —— 由定时任务或手动重试调用方自行校验权限）。
     * 执行清理旧向量+旧切片 → 重置状态 → 累加重试次数 → 重新投递 MQ。
     */
    public void autoRetry(Document document) {
        Long id = document.getId();
        // 清理旧的失败切片和向量数据
        List<Chunk> oldChunks = chunkMapper.selectList(
                new LambdaQueryWrapper<Chunk>().eq(Chunk::getDocumentId, id));
        if (!oldChunks.isEmpty()) {
            List<String> vectorIds = oldChunks.stream().map(Chunk::getVectorId).collect(Collectors.toList());
            // 从向量数据库中删除旧向量（失败记 error，方便运维发现）
            try { vectorStore.delete(vectorIds); }
            catch (Exception e) { log.error("清理旧向量失败（需手动清理）: id={}, count={}", id, vectorIds.size(), e); }
            // 从数据库中删除旧切片记录
            chunkMapper.delete(new LambdaQueryWrapper<Chunk>().eq(Chunk::getDocumentId, id));
        }
        // 重置文档状态为"处理中"（状态码1），累加重试次数
        document.setStatus(1);
        document.setChunkCount(0);
        document.setErrorMsg(null);
        document.setRetryCount(document.getRetryCount() != null ? document.getRetryCount() + 1 : 1);
        documentMapper.updateById(document);
        // 重新构建MQ消息并投递到队列
        DocumentProcessMessage msg = DocumentProcessMessage.builder()
                .documentId(document.getId())
                .filePath(document.getFilePath())
                .fileName(document.getFileName())
                .fileType(document.getFileType())
                .fileSize(document.getFileSize())
                .userId(document.getUserId())
                .title(document.getTitle())
                .build();
        rabbitTemplate.convertAndSend(RabbitMQConfig.EXCHANGE, RabbitMQConfig.ROUTING_KEY, msg);
        log.info("文档重试消息已投递: id={}, retryCount={}", id, document.getRetryCount());
    }

    // ==================== 查询 / 删除 ====================

    @Override
    public Page<DocumentVO> listDocuments(int page, int size, Long userId) {
        Page<Document> pageParam = new Page<>(page, size);
        Page<Document> result = documentMapper.selectPage(pageParam,
                new LambdaQueryWrapper<Document>().eq(Document::getUserId, userId)
                        .ne(Document::getFileType, "note")  // 排除笔记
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
            catch (Exception e) { throw new BusinessException(ResultCode.PGVECTOR_ERROR, "向量删除失败"); }
        }
        chunkMapper.delete(new LambdaQueryWrapper<Chunk>().eq(Chunk::getDocumentId, id));
        documentMapper.deleteById(id);
        try { Files.deleteIfExists(Paths.get(document.getFilePath())); }
        catch (IOException e) { log.warn("文件删除失败: {}", document.getFilePath()); }
    }

    /**
     * AI解析简历（带缓存机制）
     * 核心流程：检查缓存 → 拼接文本 → 调用LLM → 解析结果 → 持久化缓存
     * 设计目的：避免重复调用LLM，节省成本并提升响应速度
     * @param documentId 文档ID
     * @param userId 用户ID（用于权限校验）
     * @return 简历解析结果VO（包含姓名、联系方式、技能、工作经历等）
     */
    @Override
    public AnalyzeResumeVO analyzeResume(Long documentId, Long userId) {
        // 1. 校验文档存在性和权限
        Document doc = documentMapper.selectById(documentId);
        if (doc == null || !doc.getUserId().equals(userId))
            throw new BusinessException(ResultCode.NOT_FOUND, "文档不存在");

        // 2. 检查缓存：如已解析过，直接返回（避免重复调用LLM）
        ResumeAnalysis cached = resumeAnalysisMapper.selectOne(
                new LambdaQueryWrapper<ResumeAnalysis>()
                        .eq(ResumeAnalysis::getDocumentId, documentId));
        if (cached != null) {
            try {
                AnalyzeResumeVO vo = buildFromCache(cached);  // 从缓存反序列化
                log.info("简历解析命中缓存: documentId={}", documentId);
                return vo;
            } catch (Exception e) {
                // 缓存反序列化失败，降级为重新调用LLM
                log.warn("缓存反序列化失败，将重新调用LLM: documentId={}", documentId, e);
            }
        }
        // 3. 拼接所有切片内容为完整文本（按切片索引排序）
        List<Chunk> chunks = chunkMapper.selectList(
                new LambdaQueryWrapper<Chunk>().eq(Chunk::getDocumentId, documentId)
                        .orderByAsc(Chunk::getChunkIndex));
        if (chunks.isEmpty()) throw new BusinessException(ResultCode.PARAM_ERROR, "文档未处理完成");
        // 合并所有切片内容，限制最大8000字符（避免超出LLM上下文限制）
        String fullText = chunks.stream().map(Chunk::getContent).collect(Collectors.joining("\n"));
        String prompt = promptTemplateService.get("RESUME_ANALYZE_PROMPT")
                .formatted(fullText.length() > 8000 ? fullText.substring(0, 8000) : fullText);

        // 4. 调用LLM进行简历解析
        try {
            String response = aiInvoker.call(prompt, "analyzeResume");
            JsonNode node = objectMapper.readTree(JsonParseUtils.extractJsonObject(response));  // 提取并解析JSON
            // 5. 从JSON响应中提取简历字段
            String name = node.has("name") ? node.get("name").asText() : "";
            String email = node.has("email") ? node.get("email").asText() : "";
            String phone = node.has("phone") ? node.get("phone").asText() : "";
            String education = node.has("education") ? node.get("education").asText() : "";
            List<String> skills = readList(node, "skills");
            List<AnalyzeResumeVO.WorkExperience> experiences = readExperiences(node);
            List<AnalyzeResumeVO.ProjectExperience> projects = readProjects(node);
            // 6. 持久化缓存（重新查询防并发：自动解析和手动解析可能同时调LLM）
            ResumeAnalysis ra = resumeAnalysisMapper.selectOne(
                    new LambdaQueryWrapper<ResumeAnalysis>()
                            .eq(ResumeAnalysis::getDocumentId, documentId));
            boolean isUpdate = ra != null;  // 判断是新增还是更新
            if (!isUpdate) {
                ra = new ResumeAnalysis();
            }
            ra.setDocumentId(documentId);
            ra.setName(name);
            ra.setEmail(email);
            ra.setPhone(phone);
            ra.setEducation(education);
            
            // 序列化复杂字段为JSON字符串存储
            try {
                ra.setSkills(objectMapper.writeValueAsString(skills));
                ra.setExperiences(objectMapper.writeValueAsString(experiences));
                ra.setProjects(objectMapper.writeValueAsString(projects));
            } catch (Exception ex) {
                // 序列化失败时使用空数组降级
                log.warn("简历解析结果序列化失败", ex);
                ra.setSkills("[]");
                ra.setExperiences("[]");
                ra.setProjects("[]");
            }

            // 7. 写入数据库（新增或更新）
            if (isUpdate) {
                resumeAnalysisMapper.updateById(ra);
            } else {
                resumeAnalysisMapper.insert(ra);
            }
            // 8. 构建返回VO对象
            AnalyzeResumeVO vo = AnalyzeResumeVO.builder()
                    .name(name).email(email).phone(phone).education(education)
                    .skills(skills).experiences(experiences).projects(projects)
                    .build();
            vo.setCreatedTime(ra.getCreatedTime());
            log.info("简历解析完成并缓存: documentId={}", documentId);
            return vo;
        } catch (BusinessException e) {
            // 业务异常直接抛出
            throw e;
        } catch (Exception e) {
            // 系统异常记录日志并包装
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

    /**
     * 根据文件类型选择合适的阅读器解析文档内容
     * 采用策略模式处理不同文件格式，PDF 使用双重回退策略确保兼容性：
     * 1. 优先使用 ParagraphPdfDocumentReader（保持段落结构，解析质量更高）
     * 2. 若段落阅读器失败或提取内容过少，回退到 TikaDocumentReader（万能解析器）
     *
     * @param filePath 文件在本地磁盘的完整路径
     * @param ext      文件扩展名（小写，如 pdf、md、txt）
     * @return 解析后的文档列表，每个元素代表一个段落/章节
     */
    private List<org.springframework.ai.document.Document> readDocuments(String filePath, String ext) {
        // PDF 文件采用双重回退策略
        if ("pdf".equals(ext)) {
            // 策略1：优先使用段落阅读器（能更好地保持PDF的段落结构）
            try {
                // 创建段落级PDF阅读器，设置页边距为0以尽可能提取完整内容
                ParagraphPdfDocumentReader pdfReader = new ParagraphPdfDocumentReader(
                        new FileSystemResource(filePath),
                        PdfDocumentReaderConfig.builder()
                                .withPageTopMargin(0)
                                .withPageBottomMargin(0)
                                .build());
                // 执行解析
                List<org.springframework.ai.document.Document> docs = pdfReader.get();
                // 统计提取的总字符数，判断解析是否有效
                long totalChars = docs.stream()
                        .filter(d -> d.getText() != null)
                        .mapToLong(d -> d.getText().length())
                        .sum();
                // 有效内容判断：提取字符数超过50视为有效解析
                if (totalChars > 50) {
                    log.info("PDF段落阅读器成功: 段落数={}, 总字符数={}", docs.size(), totalChars);
                    return docs;
                }
                // 内容过少，记录警告并回退
                log.warn("PDF段落阅读器提取文本量过少({}字符)，回退Tika", totalChars);
            } catch (Exception e) {
                // 段落阅读器异常（如特殊加密PDF、损坏文件等），记录警告并回退
                log.warn("PDF段落阅读器异常，回退Tika: {}", e.getMessage());
            }
            // 策略2：回退到 Tika 阅读器（兼容性最强，支持各种编码和布局）
            log.info("使用Tika解析PDF: {}", filePath);
            return new TikaDocumentReader(new FileSystemResource(filePath)).get();
        }

        // 非PDF文件：根据扩展名选择对应的阅读器
        DocumentReader reader = switch (ext) {
            // Markdown 文件使用专门的 Markdown 阅读器（支持解析标题、列表等结构）
            case "md" -> new MarkdownDocumentReader(filePath);
            // 其他格式（txt、doc、docx等）统一使用 Tika 阅读器
            default -> new TikaDocumentReader(new FileSystemResource(filePath));
        };
        return reader.get();
    }

    /**
     * 补偿清理 PGVector 中已写入的向量（步骤7成功但后续MySQL写入失败时残留）。
     * 失败仅记录日志，不抛异常阻塞主流程。
     */
    private void cleanupPgVectorVectors(List<String> vectorIds, Long documentId) {
        if (vectorIds.isEmpty()) return;
        try {
            vectorStore.delete(vectorIds);
            log.info("补偿清理 PGVector 向量完成: documentId={}, count={}", documentId, vectorIds.size());
        } catch (Exception e) {
            log.error("补偿清理 PGVector 向量失败（需手动清理）: documentId={}, count={}", documentId, vectorIds.size(), e);
        }
    }

    @Override
    public Document validateOwnership(Long documentId, Long userId) {
        Document doc = documentMapper.selectById(documentId);
        if (doc == null) throw new BusinessException(ResultCode.NOT_FOUND, "简历文档不存在");
        if (!doc.getUserId().equals(userId)) throw new BusinessException(ResultCode.PARAM_ERROR, "无权使用此简历");
        if (doc.getStatus() != 2) throw new BusinessException(ResultCode.PARAM_ERROR, "简历尚未处理完成，无法使用");
        return doc;
    }

    private void markFailed(Document doc, String reason) {
        doc.setStatus(3);
        doc.setErrorMsg(reason);
        documentMapper.updateById(doc);
        log.warn("文档处理失败: id={}, name={}, reason={}", doc.getId(), doc.getFileName(), reason);
    }

    private DocumentVO toVO(Document doc) {
        return DocumentVO.builder().id(doc.getId()).userId(doc.getUserId()).title(doc.getTitle())
                .fileName(doc.getFileName()).fileType(doc.getFileType()).fileSize(doc.getFileSize())
                .status(doc.getStatus()).chunkCount(doc.getChunkCount()).createdTime(doc.getCreatedTime()).build();
    }

    private List<String> readList(JsonNode node, String field) {
        return com.aiia.utils.JsonParseUtils.readStringList(node, field);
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