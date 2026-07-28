package com.aiia.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 题库生成任务表 — 对应 question_generate_task 表
 * <p>
 * 异步生成题目时写入，消费者分段更新进度，前端轮询获取状态。
 * </p>
 */
@Data
@TableName("question_generate_task")
public class QuestionGenerateTask {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 任务唯一标识（UUID） */
    private String taskId;

    /** 所属用户 */
    private Long userId;

    /** 状态: PROCESSING/DONE/FAILED */
    private String status;

    /** 进度 0-100 */
    private Integer progress;

    /** 当前阶段描述 */
    private String progressText;

    /** 计划生成题目数 */
    private Integer totalCount;

    /** 已完成题目数 */
    private Integer completedCount;

    /** 完成后存储的题目列表 JSON */
    private String resultJson;

    /** 失败原因 */
    private String errorMsg;

    /** 原始请求参数快照 */
    private String requestJson;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updatedTime;
}
