package com.aiia.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 个人笔记实体 — 对应 kb_note 表
 */
@Data
@TableName("kb_note")
public class Note {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 所属用户ID */
    private Long userId;

    /** 笔记标题 */
    private String title;

    /** 笔记正文（Markdown） */
    private String content;

    /** AI 自动生成的摘要 */
    private String summary;

    /** 标签，逗号分隔 */
    private String tags;

    /** 分类ID */
    private Long categoryId;

    /** 是否置顶 */
    private Integer isPinned;

    /** 关联的向量文档ID（kb_document.id），用于 RAG 检索 */
    private Long documentId;

    @TableLogic
    private Integer isDeleted;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updatedTime;
}
