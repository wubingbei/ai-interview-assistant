package com.aiia.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 题库生成任务状态 VO（供前端轮询）
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class QuestionGenerateTaskVO {

    /** 任务唯一标识 */
    private String taskId;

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

    /** 完成时返回的题目列表（未完成时为 null） */
    private List<QuestionVO> questions;

    /** 失败时的错误信息 */
    private String errorMsg;
}
