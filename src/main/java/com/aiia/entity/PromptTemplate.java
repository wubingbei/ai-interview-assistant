package com.aiia.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * LLM 提示词模板实体 — 对应 prompt_template 表
 * <p>
 * 把原本硬编码在 {@code PromptTemplates} 常量中的提示词搬到数据库，
 * 支持运行时直接改库、无需重新打包/重启即可生效。
 * </p>
 */
@Data
@TableName("prompt_template")
public class PromptTemplate {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 模板唯一标识，对应代码常量名（如 SCORE_ANSWER_PROMPT） */
    private String name;

    /** 模板正文（保留 %s/%d 占位符，供 String.format 填充） */
    private String content;

    /** 用途 + 参数顺序说明，便于直接在数据库中编辑 */
    private String description;

    /** 逻辑删除: 0=未删, 1=已删 */
    @TableLogic
    private Integer isDeleted;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updatedTime;
}
