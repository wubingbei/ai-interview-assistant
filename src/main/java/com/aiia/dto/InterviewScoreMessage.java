package com.aiia.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/**
 * 面试评分 RabbitMQ 消息体。
 * <p>
 * 提交回答后投递至 {@code interview.score.queue}，消费者异步调用 LLM 评分。
 * 字段极简——消费者从 DB 加载其余上下文。
 * </p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class InterviewScoreMessage implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 待评分的 chat 记录 ID */
    private Long chatId;

    /** 所属面试记录 ID（用于加载 JD、偏好、resume_context 等上下文） */
    private Long recordId;

    /** 该题是否为面试最后一题，用于消费者判断是否触发 finishInterview */
    private boolean isLastQuestion;
}
