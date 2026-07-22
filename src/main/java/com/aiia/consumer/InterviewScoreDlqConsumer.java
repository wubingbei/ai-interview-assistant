package com.aiia.consumer;

import com.aiia.dto.InterviewScoreMessage;
import com.aiia.entity.InterviewChat;
import com.aiia.mapper.InterviewChatMapper;
import com.rabbitmq.client.Channel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * 面试评分死信队列消费者 —— 接收主队列 reject 的消息，记录失败详情。
 * <p>
 * 重试由 {@code InterviewScoreScheduler} 定时任务负责，此处仅 ack 确认消费避免死循环。
 * </p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class InterviewScoreDlqConsumer {

    private final InterviewChatMapper chatMapper;

    private static final String QUEUE = "interview.score.dlq";

    /**
     * 监听死信队列，手动 ACK。
     * <p>
     * 收到死信说明主队列消费已失败且被 reject，这里：
     * 1. 记录完整日志（含 chatId），方便排查；
     * 2. 若 chat 仍卡在 SCORING，补写 FAILED 防止永久卡死。
     * </p>
     */
    @RabbitListener(queues = QUEUE, ackMode = "MANUAL")
    public void handleDeadLetter(
            InterviewScoreMessage message,
            Channel channel,
            @Header(AmqpHeaders.DELIVERY_TAG) long deliveryTag
    ) throws IOException {
        Long chatId = message != null ? message.getChatId() : null;
        log.error("评分消息进入死信队列: chatId={}, recordId={}, isLast={}",
                chatId,
                message != null ? message.getRecordId() : null,
                message != null && message.isLastQuestion());

        // 尝试补写 FAILED（防止 chat 卡在 SCORING）
        if (chatId != null) {
            try {
                InterviewChat chat = chatMapper.selectById(chatId);
                if (chat != null && InterviewChat.SCORE_STATUS_SCORING.equals(chat.getScoreStatus())) {
                    chat.setScoreStatus(InterviewChat.SCORE_STATUS_FAILED);
                    chatMapper.updateById(chat);
                    log.info("DLQ: 已补写 FAILED, chatId={}", chatId);
                }
            } catch (Exception e) {
                log.error("DLQ: 更新 chat 失败: chatId={}", chatId, e);
            }
        }

        // 始终 ack，避免死循环
        channel.basicAck(deliveryTag, false);
    }
}
