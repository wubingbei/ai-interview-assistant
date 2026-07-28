package com.aiia.service.impl;

import com.aiia.vo.NoteVO;
import com.aiia.entity.Chunk;
import com.aiia.entity.Document;
import com.aiia.entity.Note;
import com.aiia.entity.NoteCategory;
import com.aiia.exception.BusinessException;
import com.aiia.mapper.ChunkMapper;
import com.aiia.mapper.DocumentMapper;
import com.aiia.mapper.NoteCategoryMapper;
import com.aiia.mapper.NoteMapper;
import com.aiia.response.ResultCode;
import com.aiia.service.NoteService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.*;
import java.util.stream.Collectors;

/**
 * 个人知识库笔记服务实现。
 * <p>
 * 笔记复用现有的 kb_document + kb_chunk + PGVector 基础设施进行 RAG 检索：
 * 每条笔记对应一条 kb_document（file_type='note'），分块写入 kb_chunk，
 * 向量写入 PGVector。RagService 无需任何改动即可检索笔记内容。
 * </p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NoteServiceImpl implements NoteService {

    private final NoteMapper noteMapper;
    private final NoteCategoryMapper categoryMapper;
    private final DocumentMapper documentMapper;
    private final ChunkMapper chunkMapper;
    private final VectorStore vectorStore;

    private static final int CHUNK_SIZE = com.aiia.utils.ChunkConstants.CHUNK_SIZE;
    private static final int MIN_CHUNK_SIZE_CHARS = com.aiia.utils.ChunkConstants.MIN_CHUNK_SIZE_CHARS;
    private static final int MIN_CHUNK_LENGTH_TO_EMBED = com.aiia.utils.ChunkConstants.MIN_CHUNK_LENGTH_TO_EMBED;

    /** 文档类型：知识库 */
    public static final String DOCUMENT_TYPE_KNOWLEDGE_BASE = "KNOWLEDGE_BASE";

    @Override
    @Transactional(rollbackFor = Exception.class)
    public NoteVO createNote(String title, String content, String tags, Long categoryId, Long userId) {
        if (!StringUtils.hasText(title)) throw new BusinessException(ResultCode.PARAM_ERROR, "标题不能为空");
        if (!StringUtils.hasText(content)) throw new BusinessException(ResultCode.PARAM_ERROR, "内容不能为空");

        // 1. 创建虚拟文档记录（用于 RAG 检索关联）
        Document doc = createVirtualDocument(title, userId);
        documentMapper.insert(doc);

        // 2. 分块 + 向量化
        List<String> vectorIds = new ArrayList<>();
        try {
            int chunkCount = chunkAndEmbed(content, doc.getId(), title, vectorIds);
            doc.setStatus(2);
            doc.setChunkCount(chunkCount);
            documentMapper.updateById(doc);
        } catch (Exception e) {
            // 补偿清理
            cleanupVectors(vectorIds, doc.getId());
            documentMapper.deleteById(doc.getId());
            throw new BusinessException(ResultCode.SYSTEM_ERROR, "笔记向量化失败: " + e.getMessage());
        }

        // 3. 保存笔记记录
        Note note = new Note();
        note.setUserId(userId);
        note.setTitle(title);
        note.setContent(content);
        note.setSummary(com.aiia.utils.TextUtils.truncate(content, 200));
        note.setTags(tags);
        note.setCategoryId(categoryId);
        note.setIsPinned(0);
        note.setDocumentId(doc.getId());
        noteMapper.insert(note);

        log.info("笔记创建成功: id={}, title={}, chunks={}", note.getId(), title, doc.getChunkCount());
        return toVO(note, null);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public NoteVO updateNote(Long id, String title, String content, String tags, Long categoryId, Long userId) {
        Note note = noteMapper.selectById(id);
        if (note == null || !note.getUserId().equals(userId))
            throw new BusinessException(ResultCode.NOT_FOUND, "笔记不存在");

        // 1. 清理旧向量和分块
        deleteDocumentData(note.getDocumentId());

        // 2. 创建新的虚拟文档（旧 document 已清理，新建一个）
        Document doc = createVirtualDocument(
                StringUtils.hasText(title) ? title : note.getTitle(), userId);
        documentMapper.insert(doc);

        // 3. 重新分块 + 向量化
        String newContent = content != null ? content : note.getContent();
        List<String> vectorIds = new ArrayList<>();
        try {
            int chunkCount = chunkAndEmbed(newContent, doc.getId(),
                    StringUtils.hasText(title) ? title : note.getTitle(), vectorIds);
            doc.setStatus(2);
            doc.setChunkCount(chunkCount);
            documentMapper.updateById(doc);
        } catch (Exception e) {
            cleanupVectors(vectorIds, doc.getId());
            documentMapper.deleteById(doc.getId());
            throw new BusinessException(ResultCode.SYSTEM_ERROR, "笔记向量化失败: " + e.getMessage());
        }

        // 4. 更新笔记记录
        if (StringUtils.hasText(title)) note.setTitle(title);
        note.setContent(newContent);
        note.setSummary(com.aiia.utils.TextUtils.truncate(newContent, 200));
        if (tags != null) note.setTags(tags);
        if (categoryId != null) note.setCategoryId(categoryId);
        note.setDocumentId(doc.getId());
        noteMapper.updateById(note);

        log.info("笔记更新成功: id={}", id);
        return toVO(note, null);
    }

    @Override
    public NoteVO getNote(Long id, Long userId) {
        Note note = noteMapper.selectById(id);
        if (note == null || !note.getUserId().equals(userId))
            throw new BusinessException(ResultCode.NOT_FOUND, "笔记不存在");

        String categoryName = null;
        if (note.getCategoryId() != null) {
            NoteCategory cat = categoryMapper.selectById(note.getCategoryId());
            if (cat != null) categoryName = cat.getName();
        }
        return toVO(note, categoryName);
    }

    @Override
    public Page<NoteVO> listNotes(int page, int size, Long categoryId, String keyword, Long userId) {
        LambdaQueryWrapper<Note> wrapper = new LambdaQueryWrapper<Note>()
                .eq(Note::getUserId, userId);

        if (categoryId != null) {
            wrapper.eq(Note::getCategoryId, categoryId);
        }
        if (StringUtils.hasText(keyword)) {
            wrapper.and(w -> w.like(Note::getTitle, keyword).or().like(Note::getContent, keyword));
        }
        wrapper.orderByDesc(Note::getIsPinned)
               .orderByDesc(Note::getUpdatedTime);

        Page<Note> pageParam = new Page<>(page, size);
        Page<Note> result = noteMapper.selectPage(pageParam, wrapper);

        // 批量查分类名称
        Set<Long> catIds = result.getRecords().stream()
                .map(Note::getCategoryId).filter(Objects::nonNull).collect(Collectors.toSet());
        final Map<Long, String> catNameMap;
        if (!catIds.isEmpty()) {
            List<NoteCategory> cats = categoryMapper.selectBatchIds(catIds);
            catNameMap = cats.stream().collect(Collectors.toMap(NoteCategory::getId, NoteCategory::getName));
        } else {
            catNameMap = Collections.emptyMap();
        }

        Page<NoteVO> voPage = new Page<>(page, size, result.getTotal());
        final Map<Long, String> finalMap = catNameMap;
        voPage.setRecords(result.getRecords().stream()
                .map(n -> toVO(n, finalMap.get(n.getCategoryId())))
                .collect(Collectors.toList()));
        return voPage;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteNote(Long id, Long userId) {
        Note note = noteMapper.selectById(id);
        if (note == null || !note.getUserId().equals(userId))
            throw new BusinessException(ResultCode.NOT_FOUND, "笔记不存在");

        // 清理向量 + 分块 + 文档
        deleteDocumentData(note.getDocumentId());
        // 软删除笔记
        noteMapper.deleteById(id);
        log.info("笔记已删除: id={}", id);
    }

    @Override
    public void togglePin(Long id, Long userId) {
        Note note = noteMapper.selectById(id);
        if (note == null || !note.getUserId().equals(userId))
            throw new BusinessException(ResultCode.NOT_FOUND, "笔记不存在");

        note.setIsPinned(note.getIsPinned() != null && note.getIsPinned() == 1 ? 0 : 1);
        noteMapper.updateById(note);
    }

    // ==================== 私有方法 ====================

    /**
     * 创建虚拟文档记录（file_type='note'），用于关联 RAG 检索管道
     */
    private Document createVirtualDocument(String title, Long userId) {
        Document doc = new Document();
        doc.setUserId(userId);
        doc.setTitle(title);
        doc.setFileName(title + ".md");
        doc.setFileType("note");
        doc.setDocumentType(DOCUMENT_TYPE_KNOWLEDGE_BASE);
        doc.setFileSize(0L);
        doc.setFilePath("");
        doc.setStatus(1);
        doc.setChunkCount(0);
        return doc;
    }

    /**
     * 同步分块 + 向量化（不走 MQ，直接处理短文本笔记）
     */
    private int chunkAndEmbed(String content, Long documentId, String title, List<String> vectorIds) {
        // 1. 构建 Spring AI Document
        org.springframework.ai.document.Document aiDoc =
                new org.springframework.ai.document.Document(content);
        aiDoc.getMetadata().put("document_id", documentId);
        aiDoc.getMetadata().put("file_name", title);

        // 2. 分块
        TokenTextSplitter splitter = TokenTextSplitter.builder()
                .withChunkSize(CHUNK_SIZE)
                .withMinChunkSizeChars(MIN_CHUNK_SIZE_CHARS)
                .withMinChunkLengthToEmbed(MIN_CHUNK_LENGTH_TO_EMBED)
                .withKeepSeparator(true)
                .build();
        List<org.springframework.ai.document.Document> chunks = splitter.apply(List.of(aiDoc));

        if (chunks.isEmpty()) {
            // 回退：降低限制
            TokenTextSplitter fallback = TokenTextSplitter.builder()
                    .withChunkSize(CHUNK_SIZE).withMinChunkSizeChars(10)
                    .withMinChunkLengthToEmbed(2).withKeepSeparator(true).build();
            chunks = fallback.apply(List.of(aiDoc));
        }
        if (chunks.isEmpty()) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "笔记内容过短，无法分块");
        }

        // 3. 为每个分块设置元数据
        List<Chunk> chunkRecords = new ArrayList<>();
        for (int i = 0; i < chunks.size(); i++) {
            org.springframework.ai.document.Document c = chunks.get(i);
            String vectorId = com.aiia.utils.ChunkConstants.buildVectorId(documentId, i);
            c = c.mutate().id(vectorId).build();
            c.getMetadata().put("chunk_index", i);
            // 不覆盖已有的 metadata（document_id/file_name 在构建时已设置）
            c.getMetadata().putIfAbsent("document_id", documentId);
            c.getMetadata().putIfAbsent("file_name", title);
            c.getMetadata().putIfAbsent("document_type", DOCUMENT_TYPE_KNOWLEDGE_BASE);
            chunks.set(i, c);

            String text = c.getText();
            Chunk cr = new Chunk();
            cr.setDocumentId(documentId);
            cr.setChunkIndex(i);
            cr.setContent(text);
            cr.setChunkAbstract(com.aiia.utils.TextUtils.truncate(text, 150));
            cr.setVectorId(vectorId);
            chunkRecords.add(cr);
            vectorIds.add(vectorId);
        }

        // 4. 写入 PGVector（嵌入 + 存储）
        vectorStore.add(chunks);
        log.info("笔记向量写入: docId={}, count={}", documentId, chunks.size());

        // 5. 写入 MySQL 分块记录（用于关键词检索）
        for (Chunk cr : chunkRecords) {
            chunkMapper.insert(cr);
        }

        return chunks.size();
    }

    /**
     * 清理文档关联的向量 + 分块 + 文档记录
     */
    private void deleteDocumentData(Long documentId) {
        if (documentId == null) return;

        // 清理分块
        List<Chunk> chunks = chunkMapper.selectList(
                new LambdaQueryWrapper<Chunk>().eq(Chunk::getDocumentId, documentId));
        if (!chunks.isEmpty()) {
            List<String> vectorIds = chunks.stream().map(Chunk::getVectorId).collect(Collectors.toList());
            try {
                vectorStore.delete(vectorIds);
            } catch (Exception e) {
                log.error("清理笔记向量失败: docId={}, count={}", documentId, vectorIds.size(), e);
            }
            chunkMapper.delete(new LambdaQueryWrapper<Chunk>().eq(Chunk::getDocumentId, documentId));
        }
        // 清理文档
        documentMapper.deleteById(documentId);
    }

    /**
     * 补偿清理向量
     */
    private void cleanupVectors(List<String> vectorIds, Long documentId) {
        if (vectorIds.isEmpty()) return;
        try {
            vectorStore.delete(vectorIds);
            log.info("补偿清理笔记向量完成: docId={}, count={}", documentId, vectorIds.size());
        } catch (Exception e) {
            log.error("补偿清理笔记向量失败: docId={}, count={}", documentId, vectorIds.size(), e);
        }
    }

    private NoteVO toVO(Note note, String categoryName) {
        return NoteVO.builder()
                .id(note.getId())
                .userId(note.getUserId())
                .title(note.getTitle())
                .summary(note.getSummary())
                .tags(note.getTags())
                .categoryId(note.getCategoryId())
                .categoryName(categoryName)
                .isPinned(note.getIsPinned())
                .content(note.getContent())
                .createdTime(note.getCreatedTime())
                .updatedTime(note.getUpdatedTime())
                .build();
    }
}
