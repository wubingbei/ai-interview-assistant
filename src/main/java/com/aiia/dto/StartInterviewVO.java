package com.aiia.dto;

import lombok.Builder;
import lombok.Data;

/**
 * 创建面试响应
 */
@Data
@Builder
public class StartInterviewVO {

    /** 面试会话ID */
    private Long recordId;

    /** 第一道题 */
    private NextQuestionVO firstQuestion;
}
