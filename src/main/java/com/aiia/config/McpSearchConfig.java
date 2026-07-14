package com.aiia.config;

import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

/**
 * 智谱联网搜索 MCP 客户端配置。
 * <p>
 * 仅在配置了 {@code zhipu.api-key} 时生效，通过 HTTP Streamable 协议连接智谱 MCP 服务。
 * 自动配置 {@code McpToolCallbackAutoConfiguration} 会扫描此 {@link McpSyncClient}，
 * 自动生成 {@code ToolCallbackProvider} 供 {@link ChatClientConfig} 使用。
 * </p>
 */
@Slf4j
@Configuration
@ConditionalOnExpression("'${zhipu.api-key:}' != ''")
public class McpSearchConfig {

    @Value("${zhipu.api-key}")
    private String apiKey;

    @Bean(destroyMethod = "close")
    public McpSyncClient webSearchMcpClient() {
        HttpClientStreamableHttpTransport transport = HttpClientStreamableHttpTransport
                .builder("https://open.bigmodel.cn")
                .endpoint("/api/mcp/web_search_prime/mcp")
                .customizeRequest(builder ->
                        builder.header("Authorization", "Bearer " + apiKey))
                .build();

        McpSyncClient client = McpClient.sync(transport)
                .requestTimeout(Duration.ofSeconds(60))
                .build();
        client.initialize();

        log.info("智谱搜索 MCP 客户端已连接");
        return client;
    }
}
