package com.aiia.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 知识库文档实体 — 对应 kb_document 表
 */
@Data
@TableName("kb_document")
public class Document {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 所属用户ID */
    private Long userId;

    /** 自定义简历标题 */
    private String title;

    /** 原始文件名 */
    private String fileName;

    /** 文件扩展名: pdf/md/txt/docx 等 */
    private String fileType;

    /** 文档类型: RESUME=简历, KNOWLEDGE_BASE=知识库笔记 */
    private String documentType;

    /** 文件大小（字节） */
    private Long fileSize;

    /** 磁盘存储路径 */
    private String filePath;

    /** 处理状态: 1=处理中, 2=完成, 3=失败 */
    private Integer status;

    /** 自动重试次数（最大3次），手动重试时重置为0 */
    private Integer retryCount;

    /** 最近一次失败的错误信息 */
    private String errorMsg;

    /** 切片数量 */
    private Integer chunkCount;

    /** 逻辑删除: 0=未删, 1=已删 */
    @TableLogic
    private Integer isDeleted;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updatedTime;
}
