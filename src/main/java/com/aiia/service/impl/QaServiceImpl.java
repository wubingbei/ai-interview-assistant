package com.aiia.service.impl;

import com.aiia.constant.PromptTemplates;
import com.aiia.dto.AskRequest;
import com.aiia.dto.AskResponse;
import com.aiia.exception.BusinessException;
import com.aiia.mapper.DocumentMapper;
import com.aiia.response.ResultCode;
import com.aiia.service.AiInvoker;
import com.aiia.service.QaService;
import com.aiia.service.RagService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.ai.content.Media;
import org.springframework.ai.reader.tika.TikaDocumentReader;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.stereotype.Service;
import org.springframework.util.MimeType;
import org.springframework.web.multipart.MultipartFile;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class QaServiceImpl implements QaService {

    private final AiInvoker aiInvoker;
    private final RagService ragService;
    private final DocumentMapper documentMapper;

    @Override
    public AskResponse ask(String question, List<AskRequest.HistoryEntry> history) {
        // 混合检索获取文档
        List<Document> retrievedDocs = ragService.search(question);
        log.info("混合检索: question={}, 命中={}", question, retrievedDocs.size());

        // 构建 RAG prompt：对话历史 + 检索结果 + 用户问题
        StringBuilder prompt = new StringBuilder();

        // 0. 注入对话历史（多轮记忆）
        if (history != null && !history.isEmpty()) {
            prompt.append("【对话历史】\n");
            for (AskRequest.HistoryEntry h : history) {
                prompt.append("用户：").append(h.getQuestion()).append("\n");
                prompt.append("AI：").append(h.getAnswer() != null ? h.getAnswer() : "（无回答）").append("\n\n");
            }
            prompt.append("请基于以上对话历史理解上下文，结合知识库内容回答后续问题。\n\n");
        }

        // 1. 知识库检索结果
        if (retrievedDocs.isEmpty()) {
            prompt.append("【用户问题】\n").append(question);
        } else {
            prompt.append("请根据以下知识库内容回答用户问题，不要编造知识库中没有的信息：\n\n");
            for (int i = 0; i < retrievedDocs.size(); i++) {
                String text = retrievedDocs.get(i).getText();
                prompt.append("【参考资料").append(i + 1).append("】\n").append(text).append("\n\n");
            }
            prompt.append("【用户问题】\n").append(question);
        }

        String answer = aiInvoker.call(prompt.toString(), "qaAsk");
        List<AskResponse.Source> sources = buildSources(retrievedDocs);

        return AskResponse.builder().question(question).answer(answer).sources(sources).build();
    }

    // ==================== 多模态问答 ====================

    private static final Set<String> IMAGE_EXTENSIONS = Set.of("jpg", "jpeg", "png", "gif", "webp", "bmp");

    @Override
    public AskResponse askWithFiles(String question, List<MultipartFile> files) {
        List<Media> mediaList = new ArrayList<>();
        StringBuilder extractedText = new StringBuilder();

        // 1. 分类处理文件
        if (files != null) {
            for (MultipartFile file : files) {
                if (file.isEmpty()) continue;
                String originalName = file.getOriginalFilename();
                String ext = getExtension(originalName);
                String contentType = file.getContentType();
                boolean isImage = contentType != null && contentType.startsWith("image/");

                if (isImage) {
                    // 图片 → 内存中构建 Media
                    try {
                        byte[] bytes = file.getBytes();
                        MimeType mimeType = MimeType.valueOf(contentType);
                        mediaList.add(new Media(mimeType, new ByteArrayResource(bytes, originalName)));
                        log.info("QA多模态: 图片加入上下文: {}", originalName);
                    } catch (Exception e) {
                        log.warn("图片读取失败: {}", originalName, e);
                    }
                } else {
                    // 文档 → 临时落盘 → Tika 提取文本
                    try {
                        Path tmp = Files.createTempFile("qa-upload-", "." + ext);
                        file.transferTo(tmp.toFile());
                        List<org.springframework.ai.document.Document> docs =
                                new TikaDocumentReader(new FileSystemResource(tmp.toFile())).get();
                        String text = docs.stream().map(org.springframework.ai.document.Document::getText)
                                .collect(Collectors.joining("\n"));
                        Files.deleteIfExists(tmp);

                        if (text != null && !text.isBlank()) {
                            extractedText.append("\n【上传文件：").append(originalName).append("】\n")
                                    .append(text).append("\n");
                        }
                        log.info("QA多模态: 文档文本提取完成: {}, 长度={}", originalName, text != null ? text.length() : 0);
                    } catch (Exception e) {
                        log.warn("文档文本提取失败: {}", originalName, e);
                    }
                }
            }
        }

        // 2. 构建 prompt
        StringBuilder prompt = new StringBuilder();
        boolean hasExtractedText = !extractedText.isEmpty();

        if (hasExtractedText) {
            prompt.append("以下是用户上传的文件内容，请结合这些内容回答后续问题：\n")
                    .append(extractedText).append("\n");
        }

        // RAG 混合检索（加入提取文本增强检索质量）
        String queryForRag = question + (hasExtractedText ? " " + extractedText.toString() : "");
        String ragContext = ragService.retrieveContext(queryForRag);
        if (ragContext != null && !ragContext.isBlank() && !ragContext.startsWith("（暂")) {
            prompt.append("知识库参考资料：\n").append(ragContext).append("\n\n");
        }

        prompt.append("【用户问题】\n").append(question);

        // 3. 调用 AI
        String answer;
        if (!mediaList.isEmpty()) {
            answer = aiInvoker.callMultimodal(prompt.toString(), mediaList, "qaAsk");
        } else {
            answer = aiInvoker.call(prompt.toString(), "qaAsk");
        }

        // 4. 构建 sources
        List<Document> retrievedDocs = ragService.search(queryForRag);
        List<AskResponse.Source> sources = buildSources(retrievedDocs);

        // 上传文件不作为"知识库来源"，但额外标记
        if (hasExtractedText && files != null) {
            for (MultipartFile f : files) {
                if (!f.isEmpty()) {
                    String name = f.getOriginalFilename();
                    sources.add(AskResponse.Source.builder()
                            .fileName(name != null ? name : "上传文件")
                            .snippet("（用户上传文件）").score(1.0).build());
                }
            }
        }

        return AskResponse.builder().question(question).answer(answer).sources(sources).build();
    }

    private List<AskResponse.Source> buildSources(List<Document> retrievedDocs) {
        // 第一遍：收集所有 documentId（去重）
        Set<Long> docIds = new LinkedHashSet<>();
        Map<String, Long> vectorIdToDocId = new HashMap<>();
        for (Document doc : retrievedDocs) {
            String vectorId = doc.getId();
            if (vectorId != null && vectorId.contains("_")) {
                try {
                    Long documentId = Long.parseLong(vectorId.split("_", 2)[0]);
                    docIds.add(documentId);
                    vectorIdToDocId.put(vectorId, documentId);
                } catch (NumberFormatException e) {
                    log.warn("无法解析vector_id: {}", vectorId);
                }
            }
        }

        // 批量查询，构建 id → 文件名映射
        Map<Long, String> idToFileName = new HashMap<>();
        if (!docIds.isEmpty()) {
            List<com.aiia.entity.Document> docs = documentMapper.selectByIds(new ArrayList<>(docIds));
            for (com.aiia.entity.Document kbDoc : docs) {
                idToFileName.put(kbDoc.getId(), kbDoc.getFileName());
            }
        }

        // 第二遍：构建来源列表
        List<AskResponse.Source> sources = new ArrayList<>();
        for (Document doc : retrievedDocs) {
            try {
                String vectorId = doc.getId();
                Long documentId = vectorIdToDocId.get(vectorId);
                Integer chunkIndex = null;
                if (vectorId != null && vectorId.contains("_")) {
                    try {
                        chunkIndex = Integer.parseInt(vectorId.split("_", 2)[1]);
                    } catch (NumberFormatException e) {
                        log.warn("无法解析chunk_index: {}", vectorId);
                    }
                }
                String fileName = documentId != null
                        ? idToFileName.getOrDefault(documentId, PromptTemplates.UNKNOWN_DOCUMENT)
                        : PromptTemplates.UNKNOWN_DOCUMENT;
                String content = doc.getText();
                String snippet = com.aiia.utils.TextUtils.truncate(content, 200);
                double score = doc.getScore() != null ? doc.getScore() : 0.0;
                sources.add(AskResponse.Source.builder().documentId(documentId).fileName(fileName)
                        .chunkIndex(chunkIndex).snippet(snippet)
                        .score(Math.round(score * 10000.0) / 10000.0).build());
            } catch (Exception e) { log.warn("构建来源失败: {}", doc.getId(), e); }
        }
        return sources;
    }

    private static String getExtension(String filename) {
        if (filename == null || !filename.contains(".")) return "";
        return filename.substring(filename.lastIndexOf('.') + 1).toLowerCase();
    }
}
