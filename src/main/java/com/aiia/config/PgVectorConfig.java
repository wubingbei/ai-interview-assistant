package com.aiia.config;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.pgvector.PgVectorStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;

/**
 * PGVector 向量库配置 —— 手动创建 PostgreSQL 数据源和 PgVectorStore Bean。
 * <p>
 * Spring AI 1.1.8 的 PGVector 自动配置直接注入默认 JdbcTemplate（MySQL），
 * 无法通过 yaml 属性指定 PostgreSQL 连接，需要手动构建。
 * </p>
 */
@Configuration
public class PgVectorConfig {

    @Value("${pgvector.host:localhost}")
    private String host;

    @Value("${pgvector.port:5432}")
    private int port;

    @Value("${pgvector.database:aiia_vector}")
    private String database;

    @Value("${pgvector.username:postgres}")
    private String username;

    @Value("${pgvector.password:postgres}")
    private String password;

    @Value("${pgvector.table-name:vector_store}")
    private String tableName;

    @Value("${pgvector.dimensions:1024}")
    private int dimensions;

    @Value("${pgvector.initialize-schema:true}")
    private boolean initializeSchema;

    @Bean
    public PgVectorStore vectorStore(EmbeddingModel embeddingModel) {
        HikariConfig hikariConfig = new HikariConfig();
        hikariConfig.setJdbcUrl("jdbc:postgresql://" + host + ":" + port + "/" + database);
        hikariConfig.setUsername(username);
        hikariConfig.setPassword(password);
        hikariConfig.setMaximumPoolSize(5);

        DataSource pgDataSource = new HikariDataSource(hikariConfig);
        JdbcTemplate pgJdbcTemplate = new JdbcTemplate(pgDataSource);

        return PgVectorStore.builder(pgJdbcTemplate, embeddingModel)
                .vectorTableName(tableName)
                .dimensions(dimensions)
                .idType(PgVectorStore.PgIdType.TEXT)      // 兼容 documentId_chunkIndex 格式
                .distanceType(PgVectorStore.PgDistanceType.COSINE_DISTANCE)
                .indexType(PgVectorStore.PgIndexType.HNSW)
                .initializeSchema(initializeSchema)
                .build();
    }
}
