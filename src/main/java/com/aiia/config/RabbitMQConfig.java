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

    /**
     * 持久化队列
     */
    @Bean
    public Queue documentProcessQueue() {
        return QueueBuilder.durable(QUEUE).build();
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
