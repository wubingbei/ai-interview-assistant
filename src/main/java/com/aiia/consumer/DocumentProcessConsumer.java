package com.aiia.consumer;

import com.aiia.dto.DocumentProcessMessage;
import com.aiia.service.DocumentService;
import com.rabbitmq.client.Channel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * 文档异步处理消费者 —— 从 RabbitMQ 消费文档处理消息，执行分块/向量化/PGVector写入。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DocumentProcessConsumer {

    private final DocumentService documentService;

    /**
     * 监听 document.process.queue，手动 ACK
     */
    @RabbitListener(
            queues = "${app.rabbitmq.queue:document.process.queue}",
            ackMode = "MANUAL"
    )
    public void handleDocumentProcess(
            DocumentProcessMessage message,
            Channel channel,
            @Header(AmqpHeaders.DELIVERY_TAG) long deliveryTag  // 消息的唯一标识
    ) throws IOException {
        log.info("收到文档处理消息: documentId={}, fileName={}", message.getDocumentId(), message.getFileName());
        try {
            documentService.processDocumentContent(message);
            channel.basicAck(deliveryTag, false);
            log.info("文档处理完成并 ACK: documentId={}", message.getDocumentId());
        } catch (Exception e) {
            log.error("文档处理失败: documentId={}", message.getDocumentId(), e);
            // 不重新入队，避免死循环；由 markFailed 更新 DB 状态，触发死信队列处理
            channel.basicReject(deliveryTag, false);
        }
    }
}
