package com.aiia.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 面试问答明细表 — 对应 interview_chat 表
 */
@Data
@TableName("interview_chat")
public class InterviewChat {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 所属面试会话ID */
    private Long recordId;

    /** 题目序号，从0开始 */
    private Integer questionIndex;

    /** 题目类型: tech/project/behavior */
    private String questionType;

    /** AI 面试提问 */
    private String aiQuestion;

    /** 用户回答内容 */
    private String userAnswer;

    /** 单题得分 (0-100) */
    private Integer singleScore;

    /** 标准满分回答模板 */
    private String standardAnswer;

    /** 回答优化建议 */
    private String suggestion;

    /** 逻辑删除: 0=未删, 1=已删 */
    @TableLogic
    private Integer isDeleted;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdTime;
}
