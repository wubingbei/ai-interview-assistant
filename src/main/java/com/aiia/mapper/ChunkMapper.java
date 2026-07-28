package com.aiia.mapper;

import com.aiia.entity.Chunk;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * kb_chunk 表 Mapper
 */
@Mapper
public interface ChunkMapper extends BaseMapper<Chunk> {

    /**
     * MySQL FULLTEXT 关键词检索（需要先执行 sql/kb_chunk_ft_index.sql 创建索引）
     *
     * @param keyword 检索关键词
     * @param limit   返回数量上限
     * @return 按相关性降序排列的切片列表
     */
    @Select("SELECT c.*, MATCH(c.content) AGAINST(#{keyword} IN NATURAL LANGUAGE MODE) AS relevance "
            + "FROM kb_chunk c "
            + "WHERE MATCH(c.content) AGAINST(#{keyword} IN NATURAL LANGUAGE MODE) "
            + "AND c.is_deleted = 0 "
            + "ORDER BY relevance DESC "
            + "LIMIT #{limit}")
    List<Chunk> fulltextSearch(@Param("keyword") String keyword, @Param("limit") int limit);

    /**
     * MySQL FULLTEXT 关键词检索（按文档类型过滤）
     * JOIN kb_document 过滤 document_type，仅检索指定类型的文档切片
     */
    @Select("SELECT c.*, MATCH(c.content) AGAINST(#{keyword} IN NATURAL LANGUAGE MODE) AS relevance "
            + "FROM kb_chunk c "
            + "JOIN kb_document d ON c.document_id = d.id "
            + "WHERE MATCH(c.content) AGAINST(#{keyword} IN NATURAL LANGUAGE MODE) "
            + "AND c.is_deleted = 0 "
            + "AND d.document_type = #{docType} "
            + "AND d.is_deleted = 0 "
            + "ORDER BY relevance DESC "
            + "LIMIT #{limit}")
    List<Chunk> fulltextSearchByType(@Param("keyword") String keyword, @Param("docType") String docType, @Param("limit") int limit);
}
