package com.aiia.dto;

/**
 * AI 题库解析中间结果 —— 仅在 {@code QuestionBankServiceImpl} 内部使用。
 */
public record ParsedQuestion(String type, String question, String standardAnswer, int difficulty) {}
