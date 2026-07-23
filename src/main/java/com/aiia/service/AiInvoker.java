package com.aiia.service;

import com.aiia.exception.BusinessException;
import org.springframework.ai.content.Media;
import reactor.core.publisher.Flux;

import java.util.List;

/**
 * LLM 调用统一包装器 —— 提供重试 + 熔断能力。
 * <p>
 * 所有需要调用 LLM 的 Service 注入此 Bean，通过 {@link #call} / {@link #callEntity} 发起调用，
 * 自动获得指数退避重试（最多3次）和独立熔断保护。
 * </p>
 */
public interface AiInvoker {

    /**
     * 调用 LLM 并返回文本，自动重试+熔断。
     *
     * @param prompt        提示词
     * @param operationName 操作名称（对应 yaml 中熔断器实例名）
     * @return LLM 返回的文本
     * @throws BusinessException 重试耗尽或熔断打开时抛出
     */
    String call(String prompt, String operationName);

    /**
     * 调用 LLM 并返回结构化实体，自动重试+熔断。
     *
     * @param prompt        提示词
     * @param entityType    目标实体类型
     * @param operationName 操作名称
     * @return 反序列化后的实体
     * @throws BusinessException 重试耗尽或熔断打开时抛出
     */
    <T> T callEntity(String prompt, Class<T> entityType, String operationName);

    /**
     * 流式调用 LLM（熔断保护，不重试——流式场景下重试会导致客户端收到重复数据）
     *
     * @param prompt        提示词
     * @param operationName 操作名称
     * @return 流式响应 Flux
     */
    Flux<String> stream(String prompt, String operationName);

    /**
     * 多模态调用 LLM（文本 + 图片），只熔断不重试。
     *
     * @param textPrompt    文本提示词
     * @param mediaList     图片列表（空或 null 时退化为纯文本调用）
     * @param operationName 操作名称
     * @return LLM 返回的文本
     */
    String callMultimodal(String textPrompt, List<Media> mediaList, String operationName);

    // ==================== System/User 分离调用（防 prompt injection） ====================

    /**
     * System/User 分离调用 LLM 并返回文本，自动重试+熔断。
     * <p>
     * systemPrompt 承载指令/规则/上下文，userInput 承载用户提交的数据。
     * LLM 天然更服从 system 角色，有效防御用户输入中嵌入的恶意指令。
     * </p>
     */
    String callWithSystem(String systemPrompt, String userInput, String operationName);

    /**
     * System/User 分离调用 LLM 并返回结构化实体，自动重试+熔断。
     */
    <T> T callEntityWithSystem(String systemPrompt, String userInput, Class<T> entityType, String operationName);

    /**
     * System/User 分离流式调用 LLM（熔断保护，不重试）。
     */
    Flux<String> streamWithSystem(String systemPrompt, String userInput, String operationName);
}
