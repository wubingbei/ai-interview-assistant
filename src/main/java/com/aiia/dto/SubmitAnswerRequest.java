package com.aiia.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 提交回答请求
 */
@Data
public class SubmitAnswerRequest {

    /** 面试会话ID */
    @NotNull(message = "面试ID不能为空")
    private Long recordId;

    /** 当前题目ID */
    @NotNull(message = "题目ID不能为空")
    private Long chatId;

    /** 用户回答内容 */
    @NotBlank(message = "回答内容不能为空")
    private String userAnswer;
}
