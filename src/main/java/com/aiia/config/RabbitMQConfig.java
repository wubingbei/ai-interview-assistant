package com.aiia.config;

import org.springframework.amqp.core.*;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * RabbitMQ 配置 - 文档异步处理队列
 */
@Configuration
public class RabbitMQConfig {

    public static final String QUEUE = "document.process.queue";
    public static final String EXCHANGE = "document.process.exchange";
    public static final String ROUTING_KEY = "document.process";

    // 死信队列
    public static final String DLQ_QUEUE = "document.process.dlq";
    public static final String DLX_EXCHANGE = "document.process.dlx.exchange";
    public static final String DLX_ROUTING_KEY = "document.process.dlq";

    /**
     * 持久化队列，绑定死信交换机，拒绝的消息自动进入 DLQ
     */
    @Bean
    public Queue documentProcessQueue() {
        return QueueBuilder.durable(QUEUE)
                .withArgument("x-dead-letter-exchange", DLX_EXCHANGE)
                .withArgument("x-dead-letter-routing-key", DLX_ROUTING_KEY)
                .build();
    }

    /**
     * 死信队列
     */
    @Bean
    public Queue documentProcessDlq() {
        return QueueBuilder.durable(DLQ_QUEUE).build();
    }

    /**
     * 死信交换机
     */
    @Bean
    public TopicExchange documentProcessDlxExchange() {
        return new TopicExchange(DLX_EXCHANGE, true, false);
    }

    /**
     * 死信队列绑定死信交换机
     */
    @Bean
    public Binding documentProcessDlqBinding() {
        return BindingBuilder
                .bind(documentProcessDlq())
                .to(documentProcessDlxExchange())
                .with(DLX_ROUTING_KEY);
    }

    /**
     * Topic 交换机
     */
    @Bean
    public TopicExchange documentProcessExchange() {
        return new TopicExchange(EXCHANGE, true, false);
    }

    /**
     * 绑定队列到交换机
     */
    @Bean
    public Binding documentProcessBinding() {
        return BindingBuilder
                .bind(documentProcessQueue())
                .to(documentProcessExchange())
                .with(ROUTING_KEY);
    }

    /**
     * JSON 消息转换器（替代默认的 JDK 序列化）
     */
    @Bean
    public MessageConverter jsonMessageConverter() {
        return new Jackson2JsonMessageConverter();
    }
}
