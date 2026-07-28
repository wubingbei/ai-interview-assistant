package com.aiia.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/**
 * 题库生成 RabbitMQ 消息体。
 * <p>
 * 提交生成请求后投递至 {@code question.generate.queue}，消费者异步调用 LLM 生成题目。
 * 字段极简——消费者从 DB 加载完整请求上下文。
 * </p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class QuestionGenerateMessage implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 任务唯一标识 */
    private String taskId;
}
