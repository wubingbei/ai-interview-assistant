package com.aiia.service;

import org.springframework.ai.document.Document;

import java.util.List;

/**
 * 统一 RAG 检索服务 —— 混合检索（语义 + 关键词）+ RRF 融合 + LLM 重排序。
 * <p>
 * 替代各 Service 中分散的 {@code retrieveResumeContext()}，
 * 提供统一的检索入口，提升召回质量与命中率。
 * </p>
 */
public interface RagService {

    /**
     * 混合检索（不过滤文档类型），返回原始 Spring AI Document 列表（含元数据）。
     */
    List<Document> search(String query);

    /**
     * 混合检索（按文档类型过滤），仅检索指定类型的文档切片。
     *
     * @param query   检索查询
     * @param docType 文档类型: RESUME / KNOWLEDGE_BASE
     */
    List<Document> search(String query, String docType);

    /**
     * 混合检索 + 格式化上下文（不过滤文档类型）
     */
    String retrieveContext(String query);

    /**
     * 混合检索 + 格式化上下文（按文档类型过滤）
     */
    String retrieveContext(String query, String docType);
}
