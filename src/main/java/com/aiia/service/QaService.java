package com.aiia.service;

import com.aiia.dto.AskResponse;

/**
 * RAG 智能问答服务接口
 */
public interface QaService {

    /**
     * 单轮 RAG 问答
     */
    AskResponse ask(String question);
}
