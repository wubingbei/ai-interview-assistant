package com.aiia.config;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.vectorstore.QuestionAnswerAdvisor;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.ArrayList;
import java.util.List;

/**
 * Spring AI ChatClient 和 RAG Advisor 配置
 */
@Configuration
public class ChatClientConfig {

    @Bean
    public QuestionAnswerAdvisor questionAnswerAdvisor(VectorStore vectorStore) {
        return QuestionAnswerAdvisor.builder(vectorStore)
                .searchRequest(SearchRequest.builder()
                        .query("") // 运行时自动填入用户问题
                        .topK(4)
                        .similarityThreshold(0.7)
                        .build())
                .build();
    }

    /**
     * 共享的 ChatClient Bean，不注册任何全局 Advisor。
     * 需要 RAG 的调用方（如 QaServiceImpl）通过 {@code .mutate().defaultAdvisors(advisor).build()}
     * 显式传入，避免 JD 解析、简历解析、评分等场景被意外注入向量检索上下文。
     */
    @Bean
    public ChatClient chatClient(ChatModel chatModel,
                                  @Autowired(required = false) List<ToolCallbackProvider> toolProviders) {
        var builder = ChatClient.builder(chatModel);
        if (toolProviders != null) {
            List<ToolCallback> allCallbacks = new ArrayList<>();
            toolProviders.forEach(p -> allCallbacks.addAll(List.of(p.getToolCallbacks())));
            if (!allCallbacks.isEmpty()) {
                builder.defaultToolCallbacks(allCallbacks);
            }
        }
        return builder
                .defaultSystem("""
                        你是一位资深面试官，由 AI 面试助手平台提供支持。

                        出题和评分时，优先使用自身训练知识回答。
                        仅当以下情况才调用搜索工具：
                        1. 涉及训练数据截止日期之后发布的新技术、框架、版本特性
                        2. 不确定某个 API 的最新用法、参数、或变更
                        3. 候选人提到了你完全不了解的冷门技术名词

                        以下情况禁止搜索：
                        - 计算机基础（数据结构、算法、操作系统、网络协议等）
                        - 经典框架和设计模式
                        - 通用的面试评分和评价
                        """)
                .build();
    }
}
