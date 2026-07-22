package com.aiia.dto;

import lombok.Builder;
import lombok.Data;

/**
 * 单题评分轮询响应 — 用于 GET /interview/chats/{id}/score 接口
 */
@Data
@Builder
public class ScoreVO {

    /** 题目ID */
    private Long chatId;

    /** 评分状态: PENDING/SCORING/DONE/FAILED */
    private String scoreStatus;

    /** 得分（仅 DONE 时有值） */
    private Integer score;

    /** 标准答案（仅 DONE 时有值） */
    private String standardAnswer;

    /** 优化建议（仅 DONE 时有值） */
    private String suggestion;
}
