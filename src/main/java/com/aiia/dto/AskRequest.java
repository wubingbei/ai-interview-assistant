package com.aiia.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/**
 * RAG 问答请求
 */
@Data
public class AskRequest {

    @NotBlank(message = "问题不能为空")
    @Size(max = 2000, message = "问题长度不能超过2000个字符")
    private String question;

    /** 对话历史（可选，最近N轮问答，用于多轮对话） */
    private List<HistoryEntry> history;

    @Data
    public static class HistoryEntry {
        private String question;
        private String answer;
    }
}
