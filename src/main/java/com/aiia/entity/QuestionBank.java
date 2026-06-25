package com.aiia.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * AI题库表 — 对应 question_bank 表
 */
@Data
@TableName("question_bank")
public class QuestionBank {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 所属用户ID */
    private Long userId;

    /** 题目类型: tech/project/behavior */
    private String questionType;

    /** 面试问题 */
    private String question;

    /** 标准满分回答 STAR格式 */
    private String standardAnswer;

    /** 难度: 1简单/2中等/3困难 */
    private Integer difficulty;

    /** 来源JD岗位名称 */
    private String jdTitle;

    /** 来源JD内容 */
    private String jdContent;

    /** 逻辑删除: 0=未删, 1=已删 */
    @TableLogic
    private Integer isDeleted;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdTime;
}
