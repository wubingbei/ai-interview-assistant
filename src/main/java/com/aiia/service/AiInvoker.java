package com.aiia.service;

import com.aiia.exception.BusinessException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.retry.support.RetryTemplate;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.util.function.Supplier;

/**
 * LLM 调用统一包装器 —— 提供重试 + 熔断能力。
 * <p>
 * 所有需要调用 LLM 的 Service 注入此 Bean，通过 {@link #call} / {@link #callEntity} 发起调用，
 * 自动获得指数退避重试（最多3次）和独立熔断保护。
 * </p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AiInvoker {

    private final ChatClient chatClient;
    private final RetryTemplate llmRetryTemplate;
    private final CircuitBreakerRegistry cbRegistry;

    /**
     * 调用 LLM 并返回文本，自动重试+熔断。
     *
     * @param prompt        提示词
     * @param operationName 操作名称（对应 yaml 中熔断器实例名）
     * @return LLM 返回的文本
     * @throws BusinessException 重试耗尽或熔断打开时抛出
     */
    public String call(String prompt, String operationName) {
        return executeWithResilience(
                () -> chatClient.prompt().user(prompt).call().content(),
                operationName
        );
    }

    /**
     * 调用 LLM 并返回结构化实体，自动重试+熔断。
     *
     * @param prompt        提示词
     * @param entityType    目标实体类型
     * @param operationName 操作名称
     * @return 反序列化后的实体
     * @throws BusinessException 重试耗尽或熔断打开时抛出
     */
    public <T> T callEntity(String prompt, Class<T> entityType, String operationName) {
        return executeWithResilience(
                () -> chatClient.prompt().user(prompt).call().entity(entityType),
                operationName
        );
    }

    /**
     * 流式调用 LLM（熔断保护，不重试——流式场景下重试会导致客户端收到重复数据）
     *
     * @param prompt        提示词
     * @param operationName 操作名称
     * @return 流式响应 Flux
     */
    public Flux<String> stream(String prompt, String operationName) {
        CircuitBreaker cb = cbRegistry.circuitBreaker(operationName);
        try {
            return cb.executeSupplier(() ->
                    chatClient.prompt().user(prompt).stream().content()
            );
        } catch (CallNotPermittedException e) {
            log.error("LLM 熔断 [{}]，拒绝流式调用", operationName);
            return Flux.error(new BusinessException(5002, "AI 服务暂时不可用，请稍后重试"));
        }
    }

    // ---------- 内部实现 ----------

    private <T> T executeWithResilience(Supplier<T> llmCall, String operationName) {
        CircuitBreaker cb = cbRegistry.circuitBreaker(operationName);

        try {
            return cb.executeSupplier(() ->
                    llmRetryTemplate.execute(ctx -> {
                        int attempt = ctx.getRetryCount() + 1;
                        if (ctx.getRetryCount() > 0) {
                            log.warn("LLM 重试 [{}] 第 {} 次", operationName, attempt);
                        }
                        return llmCall.get();
                    })
            );
        } catch (CallNotPermittedException e) {
            log.error("LLM 熔断 [{}]，拒绝调用", operationName);
            throw new BusinessException(5002, "AI 服务暂时不可用，请稍后重试");
        } catch (BusinessException e) {
            // 业务异常不包装，直接抛出（也不触发重试）
            throw e;
        } catch (Exception e) {
            log.error("LLM 调用失败 [{}]，重试已耗尽", operationName, e);
            throw new BusinessException(5002, "AI 服务调用失败: " + e.getMessage());
        }
    }
}
