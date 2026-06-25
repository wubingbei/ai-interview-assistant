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

    @Bean
    public ChatClient chatClient(ChatModel chatModel, QuestionAnswerAdvisor advisor) {
        return ChatClient.builder(chatModel)
                .defaultAdvisors(advisor)
                .build();
    }
}
