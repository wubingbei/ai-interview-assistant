package com.aiia.service.impl;

import com.aiia.constant.PromptTemplates;
import com.aiia.dto.AskResponse;
import com.aiia.exception.BusinessException;
import com.aiia.mapper.DocumentMapper;
import com.aiia.response.ResultCode;
import com.aiia.service.QaService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class QaServiceImpl implements QaService {

    private final ChatClient chatClient;
    private final VectorStore vectorStore;
    private final DocumentMapper documentMapper;

    @Override
    public AskResponse ask(String question) {
        List<Document> retrievedDocs = vectorStore.similaritySearch(
                SearchRequest.builder().query(question).topK(4).similarityThreshold(0.7).build());
        log.info("向量检索: question={}, 命中={}", question, retrievedDocs.size());

        // 构建 RAG prompt：检索结果作为知识库上下文
        String prompt;
        if (retrievedDocs.isEmpty()) {
            prompt = question;
        } else {
            StringBuilder ctx = new StringBuilder("请根据以下知识库内容回答用户问题，不要编造知识库中没有的信息：\n\n");
            for (int i = 0; i < retrievedDocs.size(); i++) {
                String text = retrievedDocs.get(i).getText();
                ctx.append("【参考资料").append(i + 1).append("】\n").append(text).append("\n\n");
            }
            ctx.append("【用户问题】\n").append(question);
            prompt = ctx.toString();
        }

        ChatResponse chatResponse;
        try {
            chatResponse = chatClient.prompt().user(prompt).call().chatResponse();
        } catch (Exception e) {
            log.error("LLM调用失败", e);
            throw new BusinessException(ResultCode.LLM_ERROR, "大模型调用失败: " + e.getMessage());
        }

        String answer = chatResponse.getResult().getOutput().getText();
        List<AskResponse.Source> sources = buildSources(retrievedDocs);

        return AskResponse.builder().question(question).answer(answer).sources(sources).build();
    }

    private List<AskResponse.Source> buildSources(List<Document> retrievedDocs) {
        List<AskResponse.Source> sources = new ArrayList<>();
        for (Document doc : retrievedDocs) {
            try {
                String vectorId = doc.getId();
                Long documentId = null;
                Integer chunkIndex = null;
                if (vectorId != null && vectorId.contains("_")) {
                    String[] parts = vectorId.split("_", 2);
                    try { documentId = Long.parseLong(parts[0]); chunkIndex = Integer.parseInt(parts[1]); }
                    catch (NumberFormatException e) { log.warn("无法解析vector_id: {}", vectorId); }
                }
                String fileName = PromptTemplates.UNKNOWN_DOCUMENT;
                if (documentId != null) {
                    com.aiia.entity.Document kbDoc = documentMapper.selectById(documentId);
                    if (kbDoc != null) fileName = kbDoc.getFileName();
                }
                String content = doc.getText();
                String snippet = content != null && content.length() > 200
                        ? content.substring(0, 200) + "..." : content;
                double score = doc.getScore() != null ? doc.getScore() : 0.0;
                sources.add(AskResponse.Source.builder().documentId(documentId).fileName(fileName)
                        .chunkIndex(chunkIndex).snippet(snippet)
                        .score(Math.round(score * 10000.0) / 10000.0).build());
            } catch (Exception e) { log.warn("构建来源失败: {}", doc.getId(), e); }
        }
        return sources;
    }
}
