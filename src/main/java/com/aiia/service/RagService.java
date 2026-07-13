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
     * 混合检索，返回原始 Spring AI Document 列表（含元数据）。
     * 供需要构建来源列表的场景使用（如 QaServiceImpl）。
     */
    List<Document> search(String query);

    /**
     * 混合检索入口：语义 + 关键词 → RRF 融合 → LLM 重排序 → 格式化上下文
     *
     * @param query 检索查询（通常为 JD 内容或用户问题）
     * @return 格式化后的简历上下文文本，可直接注入 LLM prompt
     */
    String retrieveContext(String query);
}
