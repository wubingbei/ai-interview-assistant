package com.aiia.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;

/**
 * 线程池配置。
 * <p>
 * 将 SSE 流式推送等长阻塞任务从 ForkJoinPool.commonPool() 中隔离，
 * 避免阻塞型 LLM 调用占满公共池导致其他异步任务饿死。
 * </p>
 */
@Configuration
public class ThreadPoolConfig {

    /**
     * SSE 流式推送专用线程池。
     * 每个 SSE 任务持有 SseEmitter 30+ 秒，需要独立池隔离。
     */
    @Bean("sseExecutor")
    public Executor sseExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(4);
        executor.setMaxPoolSize(8);
        executor.setQueueCapacity(100);
        executor.setThreadNamePrefix("sse-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
        executor.initialize();
        return executor;
    }
}
