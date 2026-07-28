package com.aiia.consumer;

import com.aiia.dto.QuestionGenerateMessage;
import com.aiia.service.impl.QuestionBankServiceImpl;
import com.rabbitmq.client.Channel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * 题库生成消费者 —— 从 RabbitMQ 消费生成消息，异步调用 LLM 生成题目。
 * <p>
 * 消息持久化 → 手动 ACK → 失败进入死信队列。
 * 采用与 {@code InterviewScoreConsumer} 相同的模式。
 * </p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class QuestionGenerateConsumer {

    private final QuestionBankServiceImpl questionBankService;

    /**
     * 监听 question.generate.queue，手动 ACK
     */
    @RabbitListener(
            queues = "${app.rabbitmq.question-generate-queue:question.generate.queue}",
            ackMode = "MANUAL"
    )
    public void handleGenerate(
            QuestionGenerateMessage message,
            Channel channel,
            @Header(AmqpHeaders.DELIVERY_TAG) long deliveryTag
    ) throws IOException {
        String taskId = message.getTaskId();
        log.info("收到题库生成消息: taskId={}", taskId);

        try {
            questionBankService.processGenerateTask(taskId);
            log.info("题库生成完成并 ACK: taskId={}", taskId);
            channel.basicAck(deliveryTag, false);
        } catch (Exception e) {
            log.error("题库生成失败, 进入死信: taskId={}", taskId, e);
            channel.basicReject(deliveryTag, false);
        }
    }
}
