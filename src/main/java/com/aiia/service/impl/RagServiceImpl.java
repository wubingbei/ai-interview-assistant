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
 * 替代各 Service 中分散的 {@code retrieveResumeContext()}，
 * 提供统一的检索入口，提升召回质量与命中率。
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

    /**
     * 混合检索，返回原始 Spring AI Document 列表（含元数据）。
     * 供需要构建来源列表的场景使用（如 QaServiceImpl）。
     */
    @Override
    public List<Document> search(String query) {
        if (query == null || query.isBlank()) return Collections.emptyList();
        try {
            List<Document> semanticDocs = semanticSearch(query);
            List<Chunk> keywordChunks = keywordSearch(query);
            List<Document> keywordDocs = convertToDocuments(keywordChunks);
            List<Document> fused = rrfFusion(semanticDocs, keywordDocs, FUSION_TOP_K);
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
    @Override
    public String retrieveContext(String query) {
        if (query == null || query.isBlank()) {
            return PromptTemplates.RAG_NO_RESULT;
        }
        try {
            // 语义检索：PGVector 向量相似度，topK=10，相似度阈值 0.5
            List<Document> semanticDocs = semanticSearch(query);
            // 关键词检索：MySQL FULLTEXT + ngram 分词，topK=10
            List<Chunk> keywordChunks = keywordSearch(query);
            List<Document> keywordDocs = convertToDocuments(keywordChunks); // Chunk → Document 统一格式

            log.info("混合检索: semantic={}, keyword={}", semanticDocs.size(), keywordDocs.size());
            // RRF 融合
            List<Document> fused = rrfFusion(semanticDocs, keywordDocs, FUSION_TOP_K);
            if (fused.isEmpty()) {
                return PromptTemplates.RAG_NO_RESULT;
            }
            // LLM 重排序
            List<Document> reranked = llmRerank(query, fused, RERANK_TOP_K);
            // 格式化
            return formatContext(reranked);
        } catch (Exception e) {
            log.warn("混合检索失败，回退到纯语义检索: {}", e.getMessage());
            return semanticFallback(query);
        }
    }

    /**
     * 语义检索（PGVector 向量相似度）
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
            log.warn("关键词检索失败（可能缺少 FULLTEXT 索引）", e);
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
                    // 写入元数据：文档ID、分块索引、向量ID
                    doc.getMetadata().put("document_id", c.getDocumentId());
                    doc.getMetadata().put("chunk_index", c.getChunkIndex());
                    doc.getMetadata().put("vector_id", c.getVectorId());
                    return doc;
                })
                .collect(Collectors.toList());
    }

    /**
     * RRF（Reciprocal Rank Fusion，倒数排名融合）算法
     * 将语义检索和关键词检索两个排序列表合并为一个统一排序列表，检测相关性最高的内容
     *
     * 算法原理：
     * - 核心公式: score(d) = Σ 1/(k + rank(d) + 1)
     * - k 是平滑参数（RRF_K=60），防止排名靠前的文档分数过高
     * - rank 从 0 开始计数（第1名rank=0，第2名rank=1）
     * - 同一文档在多个列表中出现时，分数累加
     *
     * @param listA 语义检索结果列表（已按相似度降序）
     * @param listB 关键词检索结果列表（已按相关性降序）
     * @param topK 融合后保留的文档数量（FUSION_TOP_K=8）
     * @return 按RRF分数降序排列的融合结果
     */
    private List<Document> rrfFusion(List<Document> listA, List<Document> listB, int topK) {
        // scoreMap: 存储每个文档的RRF累计分数（key=文档标识，value=RRF分数）
        Map<String, Double> scoreMap = new LinkedHashMap<>();
        // docMap: 存储文档标识到Document对象的映射
        Map<String, Document> docMap = new LinkedHashMap<>();
        // 分别累加两个检索列表的RRF分数
        accumulateRRF(listA, scoreMap, docMap);
        accumulateRRF(listB, scoreMap, docMap);

        // 按 RRF 分数降序排序，取 topK 个文档
        return scoreMap.entrySet().stream()
                .sorted(Map.Entry.<String, Double>comparingByValue().reversed())  // 分数降序
                .limit(topK)                                                       // 保留前topK个
                .map(e -> docMap.get(e.getKey()))                                  // 映射回Document对象
                .collect(Collectors.toList());
    }

    /**
     * 累加RRF分数到scoreMap中
     * 遍历单个检索结果列表，计算每个文档的RRF分数并累加到总分中
     * @param list 单个检索结果列表（语义检索或关键词检索）
     * @param scoreMap RRF分数累加映射表（key=文档标识，value=累计分数）
     * @param docMap 文档对象映射表（key=文档标识，value=Document对象）
     */
    private void accumulateRRF(List<Document> list, Map<String, Double> scoreMap, Map<String, Document> docMap) {
        for (int i = 0; i < list.size(); i++) {
            Document doc = list.get(i);
            String key = docKey(doc);  // 获取文档唯一标识（vectorId或内容前缀）
            // 计算当前文档的RRF分数：1 / (60 + 排名 + 1)
            double rrfScore = 1.0 / (RRF_K + i + 1);
            // 累加分数：如果key已存在则累加，否则初始化为rrfScore
            scoreMap.merge(key, rrfScore, Double::sum);
            // 存储文档对象（仅首次出现时存储，避免覆盖）
            docMap.putIfAbsent(key, doc);
        }
    }

    /**
     * 生成文档唯一标识键（用于 RRF 融合时的文档去重和匹配）
     * - 确保同一文档在语义检索和关键词检索结果中能被正确识别为同一个
     * @param doc Spring AI Document 对象
     * @return 文档唯一标识字符串
     */
    private String docKey(Document doc) {
        // 1. 优先获取 vectorId（最可靠的唯一标识）
        String vectorId = (String) doc.getMetadata().get("vector_id");
        if (vectorId != null) return vectorId;
        
        // 2. 回退策略：用内容前 80 字符做键（适用于无 vectorId 的场景）
        String content = doc.getText() != null ? doc.getText() : "";
        return content.length() > 80 ? content.substring(0, 80) : content;
    }

    /**
     * LLM 重排序（精排）
     * 使用大语言模型作为 Reranker，从 RRF 融合后的候选文档中选出最相关的 Top-K
     * 
     * @param query 查询文本（JD内容或用户问题）
     * @param candidates RRF融合后的候选文档列表
     * @param topK 重排序后保留的文档数量（RERANK_TOP_K=4）
     * @return 按相关性降序排列的文档列表
     */
    private List<Document> llmRerank(String query, List<Document> candidates, int topK) {
        // 1. 候选数量不足topK时，直接返回（无需重排序）
        if (candidates.size() <= topK) {
            return new ArrayList<>(candidates);
        }
        // 2. 构建 Reranker Prompt：列出所有候选文档（编号 + 截断文本）
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < candidates.size(); i++) {
            String text = candidates.get(i).getText();
            if (text == null) text = "";
            if (text.length() > 200) text = text.substring(0, 200) + "...";  // 截断至200字符，控制prompt长度
            sb.append("[").append(i).append("] ").append(text).append("\n");
        }
        // 3. 格式化 Prompt 并调用 LLM
        try {
            // 模板占位符顺序：%d=topK, %s=query, %s=候选文档列表, %d=topK
            String prompt = String.format(promptTemplateService.get("RERANKER_PROMPT"), topK, query, sb, topK);
            String response = aiInvoker.call(prompt, "reranker");
            // 4. 解析 LLM 返回的编号列表（如 "0, 2, 5, 7"）
            List<Integer> selectedIds = parseRerankerResponse(response, topK, candidates.size());
            // 5. 按 LLM 排序的编号顺序构建结果列表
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
            // 6. LLM 调用失败时，降级为使用 RRF 融合结果
            log.warn("LLM Reranker 失败，使用 RRF 融合结果: {}", e.getMessage());
        }
        // 7. 回退策略：返回 RRF 融合结果的前 topK 个
        return new ArrayList<>(candidates.subList(0, Math.min(topK, candidates.size())));
    }

    /**
     * 解析 Reranker 响应：从 LLM 返回的文本中提取文档编号列表
     * 
     * @param response LLM 返回的响应文本
     * @param topK 最多提取的编号数量
     * @param maxBound 候选文档总数（用于范围校验，编号必须 < maxBound）
     * @return 有效的文档编号列表（去重、有序、范围合法）
     */
    private List<Integer> parseRerankerResponse(String response, int topK, int maxBound) {
        List<Integer> ids = new ArrayList<>();
        // 1. 移除非数字字符（保留数字、逗号、空格），然后按分隔符分割
        String[] parts = response.replaceAll("[^0-9,，\\s]", "").split("[,\\s，]+");
        for (String part : parts) {
            try {
                int id = Integer.parseInt(part.trim());
                // 2. 三重校验：范围合法 + 不重复
                if (id >= 0 && id < maxBound && !ids.contains(id)) {
                    ids.add(id);
                    // 3. 达到 topK 数量后提前终止
                    if (ids.size() >= topK) break;
                }
            } catch (NumberFormatException ignored) {
                // 忽略无法解析为整数的部分
            }
        }
        return ids;
    }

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