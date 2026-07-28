package com.aiia.vo;

import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class NextQuestionVO {
    private Long chatId;
    private Integer questionIndex;
    private String questionType;  // tech/project/behavior
    private String question;
}
