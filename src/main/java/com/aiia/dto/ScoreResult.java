package com.aiia.dto;

/**
 * AI 评分结果 —— 从 LLM 结构化输出反序列化。
 */
public record ScoreResult(int score, String standardAnswer, String suggestion) {}
