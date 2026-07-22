package com.aiia.dto;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@Builder
public class ChatVO {
    private Long id;
    private Integer questionIndex;
    private String questionType;  // tech/project/behavior
    private String aiQuestion;
    private String userAnswer;
    private Integer singleScore;
    private String standardAnswer;
    private String suggestion;
    private String scoreStatus;
    private LocalDateTime createdTime;
}
