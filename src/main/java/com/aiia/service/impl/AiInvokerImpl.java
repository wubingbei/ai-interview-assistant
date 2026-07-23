package com.aiia.service.impl;

import com.aiia.exception.BusinessException;
import com.aiia.service.AiInvoker;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.content.Media;
import org.springframework.retry.support.RetryTemplate;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.util.List;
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
public class AiInvokerImpl implements AiInvoker {

    private final ChatClient chatClient;
    private final ChatClient chatClientNoTools;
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
    @Override
    public String call(String prompt, String operationName) {
        return executeWithResilience(
                () -> chatClient.prompt() // 创建请求构建器
                        .user(prompt)    // 设置用户提示词
                        .call()         // 同步发起请求并得到相应对象
                        .content(),     // 获取响应内容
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
    @Override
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
    @Override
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

    /**
     * 多模态调用 LLM（文本 + 图片），只熔断不重试。
     *
     * @param textPrompt    文本提示词
     * @param mediaList     图片列表（空或 null 时退化为纯文本调用）
     * @param operationName 操作名称
     * @return LLM 返回的文本
     */
    @Override
    public String callMultimodal(String textPrompt, List<Media> mediaList, String operationName) {
        if (mediaList == null || mediaList.isEmpty()) {
            return call(textPrompt, operationName);
        }

        CircuitBreaker cb = cbRegistry.circuitBreaker(operationName);
        try {
            return cb.executeSupplier(() ->
                    chatClient.prompt()
                            .user(u -> {
                                u.text(textPrompt);
                                mediaList.forEach(u::media);
                            })
                            .call()
                            .content()
            );
        } catch (CallNotPermittedException e) {
            log.error("LLM 熔断 [{}]，拒绝多模态调用", operationName);
            throw new BusinessException(5002, "AI 服务暂时不可用，请稍后重试");
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("LLM 多模态调用失败 [{}]", operationName, e);
            throw new BusinessException(5002, "AI 服务调用失败: " + e.getMessage());
        }
    }

    // ==================== System/User 分离调用（防 prompt injection） ====================

    /**
     * System/User 分离调用 LLM 并返回文本，自动重试+熔断。
     * <p>
     * 将评分规则/简历上下文放入 system message，候选人回答放入 user message。
     * LLM 对 system 角色的指令服从优先级远高于 user 角色，有效防御 prompt injection。
     * </p>
     */
    @Override
    public String callWithSystem(String systemPrompt, String userInput, String operationName) {
        return executeWithResilience(
                () -> chatClientNoTools.prompt()
                        .system(systemPrompt)
                        .user(userInput)
                        .call()
                        .content(),
                operationName
        );
    }

    /**
     * System/User 分离调用 LLM 并返回结构化实体，自动重试+熔断。
     */
    @Override
    public <T> T callEntityWithSystem(String systemPrompt, String userInput,
                                       Class<T> entityType, String operationName) {
        return executeWithResilience(
                () -> chatClientNoTools.prompt()
                        .system(systemPrompt)
                        .user(userInput)
                        .call()
                        .entity(entityType),
                operationName
        );
    }

    /**
     * System/User 分离流式调用 LLM（熔断保护，不重试）。
     */
    @Override
    public Flux<String> streamWithSystem(String systemPrompt, String userInput, String operationName) {
        CircuitBreaker cb = cbRegistry.circuitBreaker(operationName);
        try {
            return cb.executeSupplier(() ->
                    chatClientNoTools.prompt()
                            .system(systemPrompt)
                            .user(userInput)
                            .stream()
                            .content()
            );
        } catch (CallNotPermittedException e) {
            log.error("LLM 熔断 [{}]，拒绝流式调用", operationName);
            return Flux.error(new BusinessException(5002, "AI 服务暂时不可用，请稍后重试"));
        }
    }

    // ==================== 弹性执行器 ====================

    /**
     * 带熔断+重试机制的弹性执行器，保护 LLM 调用
     * 使用 Resilience4j 实现熔断器，Spring Retry 实现重试机制
     * 
     * @param <T> LLM 调用的返回类型
     * @param llmCall LLM 调用逻辑（Supplier 函数式接口）
     * @param operationName 操作名称（用于熔断器标识和日志追踪）
     * @return LLM 调用结果
     */
    private <T> T executeWithResilience(Supplier<T> llmCall, String operationName) {
        // 1. 获取熔断器实例（按 operationName 隔离，如 "analyzeResume"、"reranker"）
        CircuitBreaker cb = cbRegistry.circuitBreaker(operationName);

        try {
            // 2. 熔断器包装 + 重试模板嵌套执行
            return cb.executeSupplier(() ->      // 在对应的CircuitBreaker下运行（限流/熔断）
                    llmRetryTemplate.execute(ctx -> {   //对传入的llmCall进行重试处理
                        // 3. 重试日志记录（第1次不打印，从第2次开始打印警告）
                        int attempt = ctx.getRetryCount() + 1;
                        if (ctx.getRetryCount() > 0) {
                            log.warn("LLM 重试 [{}] 第 {} 次", operationName, attempt);
                        }
                        return llmCall.get();
                    })
            );
        } catch (CallNotPermittedException e) {
            // 4. 熔断器处于 OPEN 状态，拒绝调用（防止连续失败导致系统雪崩）
            log.error("LLM 熔断 [{}]，拒绝调用", operationName);
            throw new BusinessException(5002, "AI 服务暂时不可用，请稍后重试");
        } catch (BusinessException e) {
            // 5. 业务异常不包装，直接抛出（也不触发重试）
            throw e;
        } catch (Exception e) {
            // 6. 其他异常：重试已耗尽，包装为业务异常
            log.error("LLM 调用失败 [{}]，重试已耗尽", operationName, e);
            throw new BusinessException(5002, "AI 服务调用失败: " + e.getMessage());
        }
    }
}