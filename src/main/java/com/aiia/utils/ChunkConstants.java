package com.aiia.utils;

/**
 * 文档分块相关常量与工具方法
 */
public final class ChunkConstants {

    private ChunkConstants() {
        // 常量类，禁止实例化
    }

    /** 默认分块大小（字符数） */
    public static final int CHUNK_SIZE = 800;

    /** 最小有效分块字符数 */
    public static final int MIN_CHUNK_SIZE_CHARS = 80;

    /** 最小嵌入长度 */
    public static final int MIN_CHUNK_LENGTH_TO_EMBED = 5;

    /**
     * 构建 PGVector 向量 ID
     *
     * @param documentId 文档/笔记 ID
     * @param chunkIndex 分片序号
     * @return 向量 ID，格式 {@code "{documentId}_{chunkIndex}"}
     */
    public static String buildVectorId(Long documentId, int chunkIndex) {
        return documentId + "_" + chunkIndex;
    }
}
