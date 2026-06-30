package com.aiia.config;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.retry.backoff.ExponentialBackOffPolicy;
import org.springframework.retry.policy.SimpleRetryPolicy;
import org.springframework.retry.support.RetryTemplate;

import java.io.IOException;
import java.util.Collections;
import java.util.Map;

/**
 * Resilience4j 熔断 + Spring Retry 重试 配置
 */
@Configuration
public class ResilienceConfig {

    /**
     * LLM 调用重试模板：最多3次，指数退避（1s → 2s → 4s）
     */
    @Bean
    public RetryTemplate llmRetryTemplate() {
        RetryTemplate template = new RetryTemplate();

        // 只重试临时性异常
        Map<Class<? extends Throwable>, Boolean> retryableExceptions = Map.of(
                RuntimeException.class, true,
                IOException.class, true
        );
        SimpleRetryPolicy retryPolicy = new SimpleRetryPolicy(3, retryableExceptions);
        template.setRetryPolicy(retryPolicy);

        // 指数退避
        ExponentialBackOffPolicy backOff = new ExponentialBackOffPolicy();
        backOff.setInitialInterval(1000L);   // 1秒
        backOff.setMultiplier(2.0);           // 倍乘
        backOff.setMaxInterval(10000L);       // 最大10秒
        template.setBackOffPolicy(backOff);

        return template;
    }

    /**
     * 熔断器注册表（实例配置在 yaml 中定义）
     */
    @Bean
    public CircuitBreakerRegistry circuitBreakerRegistry() {
        return CircuitBreakerRegistry.ofDefaults();
    }
}
