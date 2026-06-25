package com.aiia.dto;

import lombok.Builder;
import lombok.Data;

/**
 * 提交回答后的响应（含打分+下一题或结束总结）
 */
@Data
@Builder
public class AnswerResultVO {

    /** 本题得分 */
    private Integer score;

    /** 标准答案 */
    private String standardAnswer;

    /** 优化建议 */
    private String suggestion;

    /** 下一题（为空则表示所有题目已完成） */
    private NextQuestionVO nextQuestion;

    /** 面试结束时的总结信息 */
    private Integer totalScore;
    private String interviewSummary;
}
