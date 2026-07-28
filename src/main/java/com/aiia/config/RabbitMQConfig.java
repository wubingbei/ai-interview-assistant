package com.aiia.config;

import org.springframework.amqp.core.*;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * RabbitMQ 配置 - 文档异步处理队列 + 面试异步评分队列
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

    // ======== 面试评分队列 ========
    public static final String INTERVIEW_SCORE_QUEUE = "interview.score.queue";
    public static final String INTERVIEW_SCORE_EXCHANGE = "interview.score.exchange";
    public static final String INTERVIEW_SCORE_ROUTING_KEY = "interview.score";
    public static final String INTERVIEW_SCORE_DLQ_QUEUE = "interview.score.dlq";
    public static final String INTERVIEW_SCORE_DLX_EXCHANGE = "interview.score.dlx.exchange";
    public static final String INTERVIEW_SCORE_DLX_ROUTING_KEY = "interview.score.dlq";

    /**
     * 持久化队列，绑定死信交换机，拒绝的消息自动进入 DLQ
     */
    @Bean
    public Queue documentProcessQueue() {
        return QueueBuilder.durable(QUEUE)
                // 关键配置：消息被拒绝时转发到死信交换机
                .withArgument("x-dead-letter-exchange", DLX_EXCHANGE)
                // 关键配置：死信消息使用的路由键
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

    // ======== 面试评分队列 Bean ========

    @Bean
    public Queue interviewScoreQueue() {
        return QueueBuilder.durable(INTERVIEW_SCORE_QUEUE)
                .withArgument("x-dead-letter-exchange", INTERVIEW_SCORE_DLX_EXCHANGE)
                .withArgument("x-dead-letter-routing-key", INTERVIEW_SCORE_DLX_ROUTING_KEY)
                .build();
    }

    @Bean
    public Queue interviewScoreDlq() {
        return QueueBuilder.durable(INTERVIEW_SCORE_DLQ_QUEUE).build();
    }

    @Bean
    public TopicExchange interviewScoreDlxExchange() {
        return new TopicExchange(INTERVIEW_SCORE_DLX_EXCHANGE, true, false);
    }

    @Bean
    public Binding interviewScoreDlqBinding() {
        return BindingBuilder
                .bind(interviewScoreDlq())
                .to(interviewScoreDlxExchange())
                .with(INTERVIEW_SCORE_DLX_ROUTING_KEY);
    }

    @Bean
    public TopicExchange interviewScoreExchange() {
        return new TopicExchange(INTERVIEW_SCORE_EXCHANGE, true, false);
    }

    @Bean
    public Binding interviewScoreBinding() {
        return BindingBuilder
                .bind(interviewScoreQueue())
                .to(interviewScoreExchange())
                .with(INTERVIEW_SCORE_ROUTING_KEY);
    }

    // ======== 题库生成队列 ========
    public static final String QUESTION_GENERATE_QUEUE = "question.generate.queue";
    public static final String QUESTION_GENERATE_EXCHANGE = "question.generate.exchange";
    public static final String QUESTION_GENERATE_ROUTING_KEY = "question.generate";
    public static final String QUESTION_GENERATE_DLQ_QUEUE = "question.generate.dlq";
    public static final String QUESTION_GENERATE_DLX_EXCHANGE = "question.generate.dlx.exchange";
    public static final String QUESTION_GENERATE_DLX_ROUTING_KEY = "question.generate.dlq";

    @Bean
    public Queue questionGenerateQueue() {
        return QueueBuilder.durable(QUESTION_GENERATE_QUEUE)
                .withArgument("x-dead-letter-exchange", QUESTION_GENERATE_DLX_EXCHANGE)
                .withArgument("x-dead-letter-routing-key", QUESTION_GENERATE_DLX_ROUTING_KEY)
                .build();
    }

    @Bean
    public Queue questionGenerateDlq() {
        return QueueBuilder.durable(QUESTION_GENERATE_DLQ_QUEUE).build();
    }

    @Bean
    public TopicExchange questionGenerateDlxExchange() {
        return new TopicExchange(QUESTION_GENERATE_DLX_EXCHANGE, true, false);
    }

    @Bean
    public Binding questionGenerateDlqBinding() {
        return BindingBuilder
                .bind(questionGenerateDlq())
                .to(questionGenerateDlxExchange())
                .with(QUESTION_GENERATE_DLX_ROUTING_KEY);
    }

    @Bean
    public TopicExchange questionGenerateExchange() {
        return new TopicExchange(QUESTION_GENERATE_EXCHANGE, true, false);
    }

    @Bean
    public Binding questionGenerateBinding() {
        return BindingBuilder
                .bind(questionGenerateQueue())
                .to(questionGenerateExchange())
                .with(QUESTION_GENERATE_ROUTING_KEY);
    }

    // ======== 全局 ========

    /**
     * JSON 消息转换器（替代默认的 JDK 序列化）
     */
    @Bean
    public MessageConverter jsonMessageConverter() {
        return new Jackson2JsonMessageConverter();
    }
}
