package com.aiia.dto;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 题库题目视图
 */
@Data
@Builder
public class QuestionVO {
    private Long id;
    private String questionType;   // tech/project/behavior
    private String question;
    private String standardAnswer; // STAR格式
    private Integer difficulty;    // 1-3
    private String jdTitle;
    private LocalDateTime createdTime;
}
