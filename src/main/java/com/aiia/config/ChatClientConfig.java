package com.aiia.config;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.vectorstore.QuestionAnswerAdvisor;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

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
    public ChatClient chatClient(ChatModel chatModel) {
        return ChatClient.builder(chatModel).build();
    }
}
