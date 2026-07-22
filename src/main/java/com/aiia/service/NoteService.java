package com.aiia.service;

import com.aiia.dto.NoteVO;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

/**
 * 个人知识库笔记服务接口
 */
public interface NoteService {

    /** 创建笔记（自动分块+向量化，同步处理） */
    NoteVO createNote(String title, String content, String tags, Long categoryId, Long userId);

    /** 更新笔记（清理旧向量+重新分块） */
    NoteVO updateNote(Long id, String title, String content, String tags, Long categoryId, Long userId);

    /** 获取笔记详情（含正文） */
    NoteVO getNote(Long id, Long userId);

    /** 分页列表（不含正文） */
    Page<NoteVO> listNotes(int page, int size, Long categoryId, String keyword, Long userId);

    /** 删除笔记 */
    void deleteNote(Long id, Long userId);

    /** 切换置顶状态 */
    void togglePin(Long id, Long userId);
}
