package com.aiia.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 文档切片实体 — 对应 kb_chunk 表
 */
@Data
@TableName("kb_chunk")
public class Chunk {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 关联的文档ID */
    private Long documentId;

    /** 切片在文档中的序号（0-based） */
    private Integer chunkIndex;

    /** 切片文本内容 */
    private String content;

    /** 切片摘要，前端展示用 */
    private String chunkAbstract;

    /** PGVector 向量ID，格式: {documentId}_{chunkIndex} */
    private String vectorId;

    /** 逻辑删除: 0=未删, 1=已删 */
    @TableLogic
    private Integer isDeleted;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdTime;
}
