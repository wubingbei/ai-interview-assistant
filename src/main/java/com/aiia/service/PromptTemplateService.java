package com.aiia.service;

/**
 * 提示词模板服务 —— 提供数据库存储的 LLM 提示词读取入口。
 * <p>
 * 各业务 Service 通过 {@link #get(String)} 按名称取模板，取到的字符串仍用
 * {@code String.format(...)} 填充占位符（渲染方式不变）。修改提示词直接改数据库
 * {@code prompt_template} 表即可，下次调用自动生效，无需重新打包/重启。
 * </p>
 */
public interface PromptTemplateService {

    /**
     * 按名称获取提示词模板正文。
     * <p>
     * 优先读数据库；库中缺失或查询异常时，回退到 {@code PromptTemplates} 中的默认常量，
     * 保证永不返回 null、AI 功能始终可用。
     * </p>
     *
     * @param name 模板唯一标识（对应常量名，如 {@code SCORE_ANSWER_PROMPT}）
     * @return 模板正文（含 %s/%d 占位符）
     */
    String get(String name);
}
