package com.aiia.consumer;

import com.aiia.dto.InterviewScoreMessage;
import com.aiia.entity.InterviewChat;
import com.aiia.mapper.InterviewChatMapper;
import com.aiia.service.impl.InterviewServiceImpl;
import com.rabbitmq.client.Channel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * 面试评分消费者 —— 从 RabbitMQ 消费评分消息，异步调用 LLM 评分。
 * <p>
 * 消息持久化 → 手动 ACK → 失败进入死信队列，替代原来的 CompletableFuture 内存任务。
 * </p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class InterviewScoreConsumer {

    private final InterviewServiceImpl interviewService;
    private final InterviewChatMapper chatMapper;

    /**
     * 监听 interview.score.queue，手动 ACK
     */
    @RabbitListener(
            queues = "${app.rabbitmq.interview-score-queue:interview.score.queue}",
            ackMode = "MANUAL"
    )
    public void handleScore(
            InterviewScoreMessage message,
            Channel channel,
            @Header(AmqpHeaders.DELIVERY_TAG) long deliveryTag
    ) throws IOException {
        Long chatId = message.getChatId();
        log.info("收到评分消息: chatId={}, recordId={}, isLast={}",
                chatId, message.getRecordId(), message.isLastQuestion());

        // 1. 幂等：chat 不存在则丢弃
        InterviewChat chat = chatMapper.selectById(chatId);
        if (chat == null) {
            log.warn("评分消息丢弃: chat 不存在, chatId={}", chatId);
            channel.basicAck(deliveryTag, false);
            return;
        }

        // 2. 幂等：已评分完成
        if (InterviewChat.SCORE_STATUS_DONE.equals(chat.getScoreStatus())) {
            log.info("评分消息丢弃: 已完成评分, chatId={}", chatId);
            channel.basicAck(deliveryTag, false);
            return;
        }

        // 3. 标记为 SCORING（防并发重复消费——prefetch=1 保证单线程，但显式标记更安全）
        chat.setScoreStatus(InterviewChat.SCORE_STATUS_SCORING);
        chatMapper.updateById(chat);

        try {
            // 4. 执行 LLM 评分（复用 InterviewServiceImpl 的评分逻辑）
            interviewService.scoreChatAndFinish(chatId, message.getRecordId(), message.isLastQuestion());

            log.info("评分完成并 ACK: chatId={}", chatId);
            channel.basicAck(deliveryTag, false);
        } catch (Exception e) {
            log.error("评分失败, 进入死信: chatId={}", chatId, e);
            // 5. 标记 FAILED
            chat.setScoreStatus(InterviewChat.SCORE_STATUS_FAILED);
            chatMapper.updateById(chat);
            // 拒绝且不重新入队 → 进入 DLQ
            channel.basicReject(deliveryTag, false);
        }
    }
}
