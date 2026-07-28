package com.aiia.service.impl;

import com.aiia.constant.PromptTemplates;
import com.aiia.entity.Chunk;
import com.aiia.mapper.ChunkMapper;
import com.aiia.service.AiInvoker;
import com.aiia.service.PromptTemplateService;
import com.aiia.service.RagService;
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
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RagServiceImpl implements RagService {

    private final VectorStore vectorStore;
    private final ChunkMapper chunkMapper;
    private final AiInvoker aiInvoker;
    private final PromptTemplateService promptTemplateService;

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

    // ==================== 不过滤类型的入口（兼容旧调用） ====================

    @Override
    public List<Document> search(String query) {
        return doSearch(query, null);
    }

    @Override
    public String retrieveContext(String query) {
        return doRetrieveContext(query, null);
    }

    // ==================== 按文档类型过滤的入口 ====================

    @Override
    public List<Document> search(String query, String docType) {
        return doSearch(query, docType);
    }

    @Override
    public String retrieveContext(String query, String docType) {
        return doRetrieveContext(query, docType);
    }

    // ==================== 核心逻辑 ====================

    private List<Document> doSearch(String query, String docType) {
        if (query == null || query.isBlank()) return Collections.emptyList();
        try {
            List<Document> semanticDocs = semanticSearch(query, docType);
            List<Chunk> keywordChunks = keywordSearch(query, docType);
            List<Document> keywordDocs = convertToDocuments(keywordChunks);
            List<Document> fused = rrfFusion(semanticDocs, keywordDocs, FUSION_TOP_K);
            return llmRerank(query, fused, RERANK_TOP_K);
        } catch (Exception e) {
            log.warn("混合检索失败，回退语义检索", e);
            return semanticFallbackDocs(query, docType);
        }
    }

    private String doRetrieveContext(String query, String docType) {
        if (query == null || query.isBlank()) {
            return PromptTemplates.RAG_NO_RESULT;
        }
        try {
            List<Document> semanticDocs = semanticSearch(query, docType);
            List<Chunk> keywordChunks = keywordSearch(query, docType);
            List<Document> keywordDocs = convertToDocuments(keywordChunks);

            log.info("混合检索: semantic={}, keyword={}, docType={}", semanticDocs.size(), keywordDocs.size(), docType);
            List<Document> fused = rrfFusion(semanticDocs, keywordDocs, FUSION_TOP_K);
            if (fused.isEmpty()) {
                return PromptTemplates.RAG_NO_RESULT;
            }
            List<Document> reranked = llmRerank(query, fused, RERANK_TOP_K);
            return formatContext(reranked);
        } catch (Exception e) {
            log.warn("混合检索失败，回退到纯语义检索: {}", e.getMessage());
            return semanticFallback(query, docType);
        }
    }

    // ==================== 语义检索 ====================

    private List<Document> semanticSearch(String query, String docType) {
        try {
            SearchRequest.Builder builder = SearchRequest.builder()
                    .query(query)
                    .topK(SEMANTIC_TOP_K)
                    .similarityThreshold(SEMANTIC_THRESHOLD);

            // 按文档类型过滤：在 PGVector 的 metadata JSON 上添加过滤条件
            if (docType != null) {
                builder.filterExpression("document_type == '" + docType + "'");
            }

            return vectorStore.similaritySearch(builder.build());
        } catch (Exception e) {
            log.warn("语义检索失败", e);
            return Collections.emptyList();
        }
    }

    // ==================== 关键词检索 ====================

    private List<Chunk> keywordSearch(String query, String docType) {
        try {
            String keyword = query.length() > 200 ? query.substring(0, 200) : query;
            if (docType != null) {
                return chunkMapper.fulltextSearchByType(keyword, docType, KEYWORD_TOP_K);
            } else {
                return chunkMapper.fulltextSearch(keyword, KEYWORD_TOP_K);
            }
        } catch (Exception e) {
            log.warn("关键词检索失败", e);
            return Collections.emptyList();
        }
    }

    // ==================== Chunk 转换 ====================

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

    private List<Document> rrfFusion(List<Document> listA, List<Document> listB, int topK) {
        Map<String, Double> scoreMap = new LinkedHashMap<>();
        Map<String, Document> docMap = new LinkedHashMap<>();
        accumulateRRF(listA, scoreMap, docMap);
        accumulateRRF(listB, scoreMap, docMap);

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

        String content = doc.getText() != null ? doc.getText() : "";
        return content.length() > 80 ? content.substring(0, 80) : content;
    }

    // ==================== LLM 重排序 ====================

    private List<Document> llmRerank(String query, List<Document> candidates, int topK) {
        if (candidates.size() <= topK) {
            return new ArrayList<>(candidates);
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < candidates.size(); i++) {
            String text = candidates.get(i).getText();
            if (text == null) text = "";
            if (text.length() > 200) text = com.aiia.utils.TextUtils.truncate(text, 200);
            sb.append("[").append(i).append("] ").append(text).append("\n");
        }
        try {
            String prompt = String.format(promptTemplateService.get("RERANKER_PROMPT"), topK, query, sb, topK);
            String response = aiInvoker.call(prompt, "reranker");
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
        return new ArrayList<>(candidates.subList(0, Math.min(topK, candidates.size())));
    }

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

    // ==================== 回退 ====================

    private String semanticFallback(String query, String docType) {
        try {
            List<Document> docs = semanticFallbackDocs(query, docType);
            return formatContext(docs);
        } catch (Exception e) {
            return PromptTemplates.RAG_ERROR;
        }
    }

    private List<Document> semanticFallbackDocs(String query, String docType) {
        try {
            SearchRequest.Builder builder = SearchRequest.builder()
                    .query(query)
                    .topK(RERANK_TOP_K)
                    .similarityThreshold(SEMANTIC_THRESHOLD);
            if (docType != null) {
                builder.filterExpression("document_type == '" + docType + "'");
            }
            return vectorStore.similaritySearch(builder.build());
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }
}
