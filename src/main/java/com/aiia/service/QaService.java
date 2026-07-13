package com.aiia.service;

import com.aiia.dto.AskResponse;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/**
 * RAG 智能问答服务接口
 */
public interface QaService {

    /**
     * 单轮 RAG 问答（纯文本）
     */
    AskResponse ask(String question);

    /**
     * 多模态问答（文本 + 图片/文件上传）
     */
    AskResponse askWithFiles(String question, List<MultipartFile> files);
}
