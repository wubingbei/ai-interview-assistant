package com.aiia.consumer;

import com.aiia.dto.DocumentProcessMessage;
import com.aiia.entity.Document;
import com.aiia.mapper.DocumentMapper;
import com.rabbitmq.client.Channel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * 死信队列消费者 —— 接收主队列 reject 的消息，记录失败详情，不做重投。
 * <p>
 * 重投由 {@code DocumentProcessScheduler} 定时任务负责，此处仅 ack 确认消费避免死循环。
 * </p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DocumentProcessDlqConsumer {

    private final DocumentMapper documentMapper;

    private static final String QUEUE = "document.process.dlq";

    /**
     * 监听死信队列，手动 ACK。
     * <p>
     * 收到死信说明主队列消费已失败且被 reject，这里只做两件事：
     * 1. 记录完整日志（含消息体），方便排查；
     * 2. 把失败的 document 记录的 error_msg 补上"消息进入死信"，补充标记。
     * </p>
     */
    @RabbitListener(queues = QUEUE, ackMode = "MANUAL")
    public void handleDeadLetter(
            DocumentProcessMessage message,
            Channel channel,
            @Header(AmqpHeaders.DELIVERY_TAG) long deliveryTag
    ) throws IOException {
        Long documentId = message != null ? message.getDocumentId() : null;
        log.error("文档处理消息进入死信队列(已丢失): documentId={}, fileName={}, filePath={}",
                documentId,
                message != null ? message.getFileName() : "null",
                message != null ? message.getFilePath() : "null");

        // 尝试更新 kb_document 的错误信息
        if (documentId != null) {
            try {
                Document doc = documentMapper.selectById(documentId);
                if (doc != null) {
                    String existing = doc.getErrorMsg();
                    String append = "消息进入死信队列（消费者 reject 且重试耗尽）";
                    doc.setErrorMsg(existing != null && !existing.isBlank()
                            ? existing + "; " + append : append);
                    documentMapper.updateById(doc);
                }
            } catch (Exception e) {
                log.error("DLQ: 更新文档 error_msg 失败: documentId={}", documentId, e);
            }
        }

        // 确认消费，不从 DLQ 重新投递（避免死循环）
        channel.basicAck(deliveryTag, false);
    }
}
