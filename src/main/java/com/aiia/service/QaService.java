package com.aiia.service;

import com.aiia.dto.AskResponse;
import com.aiia.vo.QaSessionVO;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/**
 * RAG 智能问答服务接口
 */
public interface QaService {

    /**
     * RAG 问答（纯文本，历史从 DB 加载）
     *
     * @param question  用户问题
     * @param sessionId 会话ID（null 则自动创建新会话）
     * @param userId    当前用户ID
     */
    AskResponse ask(String question, Long sessionId, Long userId);

    /**
     * 多模态问答（文本 + 图片/文件上传）
     */
    AskResponse askWithFiles(String question, List<MultipartFile> files);

    /**
     * 当前用户的会话列表
     */
    List<QaSessionVO> listSessions(Long userId);

    /**
     * 获取某个会话的全部消息
     */
    List<AskResponse.MessageVO> getMessages(Long sessionId, Long userId);

    /**
     * 删除会话（级联软删除消息）
     */
    void deleteSession(Long sessionId, Long userId);
}
