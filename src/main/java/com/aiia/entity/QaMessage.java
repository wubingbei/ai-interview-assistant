package com.aiia.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * Q&A 消息 — 对应 qa_message 表
 */
@Data
@TableName("qa_message")
public class QaMessage {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 所属会话ID */
    private Long sessionId;

    /** 用户问题 */
    private String question;

    /** AI 回答 */
    private String answer;

    /** 引用来源 JSON（AskResponse.Source 列表序列化） */
    private String sourcesJson;

    /** 逻辑删除: 0=未删, 1=已删 */
    @TableLogic
    private Integer isDeleted;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdTime;
}
