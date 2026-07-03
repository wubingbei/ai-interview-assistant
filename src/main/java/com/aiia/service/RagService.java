package com.aiia.service;

import com.aiia.constant.PromptTemplates;
import com.aiia.entity.Chunk;
import com.aiia.mapper.ChunkMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.stream.Collectors;

/**
 * 统一 RAG 检索服务 —— 混合检索（语义 + 关键词）+ RRF 融合 + LLM 重排序。
 * <p>
 * 替代各 Service 中分散的 {@code retrieveResumeContext()}，
 * 提供统一的检索入口，提升召回质量与命中率。
 * </p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RagService {

    private final VectorStore vectorStore;
    private final ChunkMapper chunkMapper;
    private final AiInvoker aiInvoker;

    /** RRF 融合参数（经典值 k=60） */
    private static final int RRF_K = 60;
    /** 语义检索候选数 */
    private static final int SEMANTIC_TOP_K = 10;
    /** 关键词检索候选数 */
    private static final int KEYWORD_TOP_K = 10;
    /** 融合后保留数 */
    private static final int FUSION_TOP_K = 8;
    /** 重排序后保留数 */
    private static final int RERANK_TOP_K = 4;
    /** 语义检索阈值 */
    private static final double SEMANTIC_THRESHOLD = 0.5;

    // ==================== 公开 API ====================

    /**
     * 混合检索，返回原始 Spring AI Document 列表（含元数据）。
     * 供需要构建来源列表的场景使用（如 QaServiceImpl）。
     */
    public List<org.springframework.ai.document.Document> search(String query) {
        if (query == null || query.isBlank()) return Collections.emptyList();
        try {
            List<org.springframework.ai.document.Document> semanticDocs = semanticSearch(query);
            List<Chunk> keywordChunks = keywordSearch(query);
            List<org.springframework.ai.document.Document> keywordDocs = convertToDocuments(keywordChunks);
            List<org.springframework.ai.document.Document> fused = rrfFusion(semanticDocs, keywordDocs, FUSION_TOP_K);
            return llmRerank(query, fused, RERANK_TOP_K);
        } catch (Exception e) {
            log.warn("混合检索失败，回退语义检索", e);
            return semanticFallbackDocs(query);
        }
    }

    /**
     * 混合检索入口：语义 + 关键词 → RRF 融合 → LLM 重排序 → 格式化上下文
     *
     * @param query 检索查询（通常为 JD 内容或用户问题）
     * @return 格式化后的简历上下文文本，可直接注入 LLM prompt
     */
    public String retrieveContext(String query) {
        if (query == null || query.isBlank()) {
            return PromptTemplates.RAG_NO_RESULT;
        }

        try {
            // Step 1: 双路召回
            List<Document> semanticDocs = semanticSearch(query);
            List<Chunk> keywordChunks = keywordSearch(query);
            List<Document> keywordDocs = convertToDocuments(keywordChunks);

            log.info("混合检索: semantic={}, keyword={}", semanticDocs.size(), keywordDocs.size());

            // Step 2: RRF 融合
            List<Document> fused = rrfFusion(semanticDocs, keywordDocs, FUSION_TOP_K);
            if (fused.isEmpty()) {
                return PromptTemplates.RAG_NO_RESULT;
            }

            // Step 3: LLM 重排序
            List<Document> reranked = llmRerank(query, fused, RERANK_TOP_K);

            // Step 4: 格式化
            return formatContext(reranked);

        } catch (Exception e) {
            log.warn("混合检索失败，回退到纯语义检索: {}", e.getMessage());
            return semanticFallback(query);
        }
    }

    // ==================== 双路召回 ====================

    /**
     * 语义检索（Milvus 向量相似度）
     */
    private List<Document> semanticSearch(String query) {
        try {
            return vectorStore.similaritySearch(
                    SearchRequest.builder()
                            .query(query)
                            .topK(SEMANTIC_TOP_K)
                            .similarityThreshold(SEMANTIC_THRESHOLD)
                            .build()
            );
        } catch (Exception e) {
            log.warn("语义检索失败", e);
            return Collections.emptyList();
        }
    }

    /**
     * 关键词检索（MySQL FULLTEXT + ngram）
     */
    private List<Chunk> keywordSearch(String query) {
        try {
            // 截取前 200 字符，避免 FULLTEXT 查询过长
            String keyword = query.length() > 200 ? query.substring(0, 200) : query;
            return chunkMapper.fulltextSearch(keyword, KEYWORD_TOP_K);
        } catch (Exception e) {
            log.warn("关键词检索失败（可能缺少 FULLTEXT 索引，请执行 sql/kb_chunk_ft_index.sql）", e);
            return Collections.emptyList();
        }
    }

    /**
     * 将 Chunk 实体转换为 Spring AI Document（用于 RRF 融合）
     */
    private List<Document> convertToDocuments(List<Chunk> chunks) {
        return chunks.stream()
                .map(c -> {
                    Document doc = new Document(c.getContent());
                    doc.getMetadata().put("document_id", c.getDocumentId());
                    doc.getMetadata().put("chunk_index", c.getChunkIndex());
                    doc.getMetadata().put("vector_id", c.getVectorId());
                    return doc;
                })
                .collect(Collectors.toList());
    }

    // ==================== RRF 融合 ====================

    /**
     * Reciprocal Rank Fusion——将两个排序列表合并为一个。
     * 公式: score(d) = Σ 1/(k + rank(d) + 1)，其中 rank 从 0 开始。
     */
    private List<Document> rrfFusion(List<Document> listA, List<Document> listB, int topK) {
        // 用内容哈希作为文档标识
        Map<String, Double> scoreMap = new LinkedHashMap<>();
        Map<String, Document> docMap = new LinkedHashMap<>();

        accumulateRRF(listA, scoreMap, docMap);
        accumulateRRF(listB, scoreMap, docMap);

        // 按 RRF 分数降序，取 topK
        return scoreMap.entrySet().stream()
                .sorted(Map.Entry.<String, Double>comparingByValue().reversed())
                .limit(topK)
                .map(e -> docMap.get(e.getKey()))
                .collect(Collectors.toList());
    }

    private void accumulateRRF(List<Document> list, Map<String, Double> scoreMap, Map<String, Document> docMap) {
        for (int i = 0; i < list.size(); i++) {
            Document doc = list.get(i);
            String key = docKey(doc);
            double rrfScore = 1.0 / (RRF_K + i + 1);
            scoreMap.merge(key, rrfScore, Double::sum);
            docMap.putIfAbsent(key, doc);
        }
    }

    private String docKey(Document doc) {
        String vectorId = (String) doc.getMetadata().get("vector_id");
        if (vectorId != null) return vectorId;
        // 回退：用内容前 80 字符做键
        String content = doc.getText() != null ? doc.getText() : "";
        return content.length() > 80 ? content.substring(0, 80) : content;
    }

    // ==================== LLM 重排序 ====================

    /**
     * 使用 LLM 作为 Reranker，从候选中选出最相关的 Top-K。
     */
    private List<Document> llmRerank(String query, List<Document> candidates, int topK) {
        if (candidates.size() <= topK) {
            return new ArrayList<>(candidates);
        }

        // 构建 Reranker prompt
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < candidates.size(); i++) {
            String text = candidates.get(i).getText();
            if (text == null) text = "";
            if (text.length() > 200) text = text.substring(0, 200) + "...";
            sb.append("[").append(i).append("] ").append(text).append("\n");
        }

        String prompt = String.format(PromptTemplates.RERANKER_PROMPT,
                query, sb.toString(), topK);

        try {
            String response = aiInvoker.call(prompt, "reranker");
            // 解析出编号列表
            List<Integer> selectedIds = parseRerankerResponse(response, topK, candidates.size());
            List<Document> result = new ArrayList<>();
            for (int id : selectedIds) {
                if (id >= 0 && id < candidates.size()) {
                    result.add(candidates.get(id));
                }
            }
            if (!result.isEmpty()) {
                log.info("Reranker 选出 {} 个文档（候选{}个）", result.size(), candidates.size());
                return result;
            }
        } catch (Exception e) {
            log.warn("LLM Reranker 失败，使用 RRF 融合结果: {}", e.getMessage());
        }
        // 回退：返回前 topK
        return new ArrayList<>(candidates.subList(0, Math.min(topK, candidates.size())));
    }

    /**
     * 解析 Reranker 响应：提取数字编号
     */
    private List<Integer> parseRerankerResponse(String response, int topK, int maxBound) {
        List<Integer> ids = new ArrayList<>();
        String[] parts = response.replaceAll("[^0-9,，\\s]", "").split("[,\\s，]+");
        for (String part : parts) {
            try {
                int id = Integer.parseInt(part.trim());
                if (id >= 0 && id < maxBound && !ids.contains(id)) {
                    ids.add(id);
                    if (ids.size() >= topK) break;
                }
            } catch (NumberFormatException ignored) {
            }
        }
        return ids;
    }

    // ==================== 格式化 ====================

    /**
     * 将检索结果格式化为可注入 prompt 的文本
     */
    private String formatContext(List<Document> docs) {
        if (docs.isEmpty()) return PromptTemplates.RAG_NO_RESULT;

        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < docs.size(); i++) {
            String prefix = PromptTemplates.RESUME_FRAGMENT_PREFIX;
            sb.append(prefix).append(i + 1).append("】\n")
                    .append(docs.get(i).getText()).append("\n\n");
        }
        return sb.toString();
    }

    /**
     * 语义检索回退（当混合检索整体失败时）
     */
    private String semanticFallback(String query) {
        try {
            List<Document> docs = semanticFallbackDocs(query);
            return formatContext(docs);
        } catch (Exception e) {
            return PromptTemplates.RAG_ERROR;
        }
    }

    private List<Document> semanticFallbackDocs(String query) {
        try {
            return vectorStore.similaritySearch(
                    SearchRequest.builder()
                            .query(query)
                            .topK(RERANK_TOP_K)
                            .similarityThreshold(SEMANTIC_THRESHOLD)
                            .build()
            );
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }
}
