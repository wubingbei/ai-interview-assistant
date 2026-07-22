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

    /** 评分状态: PENDING/SCORING/DONE/FAILED */
    private String scoreStatus;

    /** 评分重试次数（调度器自动重试用，首次为0） */
    private Integer retryCount;

    // ======== 评分状态常量 ========
    public static final String SCORE_STATUS_PENDING = "PENDING";
    public static final String SCORE_STATUS_SCORING = "SCORING";
    public static final String SCORE_STATUS_DONE = "DONE";
    public static final String SCORE_STATUS_FAILED = "FAILED";

    /** 逻辑删除: 0=未删, 1=已删 */
    @TableLogic
    private Integer isDeleted;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updatedTime;
}
