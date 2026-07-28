package com.aiia.dto;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * RAG 问答响应
 */
@Data
@Builder
public class AskResponse {

    /** 用户问题 */
    private String question;

    /** AI 回答 */
    private String answer;

    /** 引用来源列表 */
    private List<Source> sources;

    /** 会话ID */
    @JsonSerialize(using = ToStringSerializer.class)
    private Long sessionId;

    /** 当前会话全部消息（含本条） */
    private List<MessageVO> messages;

    /**
     * 引用来源
     */
    @Data
    @Builder
    public static class Source {
        /** 文档ID */
        private Long documentId;
        /** 文档名称 */
        private String fileName;
        /** 切片序号 */
        private Integer chunkIndex;
        /** 切片内容片段（截取前200字） */
        private String snippet;
        /** 相似度分数 */
        private Double score;
    }

    /**
     * 会话消息
     */
    @Data
    @Builder
    public static class MessageVO {
        @JsonSerialize(using = ToStringSerializer.class)
        private Long id;
        private String question;
        private String answer;
        private List<Source> sources;
        private LocalDateTime createdTime;
    }
}
