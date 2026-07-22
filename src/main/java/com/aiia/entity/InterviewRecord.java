package com.aiia.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 面试会话总表 — 对应 interview_record 表
 */
@Data
@TableName("interview_record")
public class InterviewRecord {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 所属用户ID */
    private Long userId;

    /** 岗位名称 */
    private String jdTitle;

    /** 岗位JD文本 */
    private String jdContent;

    /** 面试状态: 0=进行中, 1=已结束 */
    private Integer status;

    /** 本场面试题目总数 */
    private Integer questionCount;

    /** 面试偏好（用户自由描述，LLM自行理解） */
    private String preference;

    /** 简历全文+参考知识上下文（创建时缓存，不参与默认查询，答题时走 Redis→DB 回源） */
    @TableField(select = false)
    private String resumeContext;

    /** 本场面试综合总分 */
    private Integer totalScore;

    /** 面试整体总结评价 */
    private String interviewSummary;

    /** 逻辑删除: 0=未删, 1=已删 */
    @TableLogic
    private Integer isDeleted;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updatedTime;
}
