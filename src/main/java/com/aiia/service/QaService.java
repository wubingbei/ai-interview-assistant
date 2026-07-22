package com.aiia.service;

import com.aiia.dto.AskRequest;
import com.aiia.dto.AskResponse;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/**
 * RAG 智能问答服务接口
 */
public interface QaService {

    /**
     * RAG 问答（纯文本，支持多轮对话历史）
     */
    AskResponse ask(String question, List<AskRequest.HistoryEntry> history);

    /**
     * 多模态问答（文本 + 图片/文件上传）
     */
    AskResponse askWithFiles(String question, List<MultipartFile> files);
}
