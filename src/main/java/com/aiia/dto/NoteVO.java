package com.aiia.dto;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 笔记列表/详情响应 VO
 */
@Data
@Builder
public class NoteVO {

    private Long id;
    private Long userId;
    private String title;
    private String summary;
    private String tags;
    private Long categoryId;
    private String categoryName;
    private Integer isPinned;
    /** 正文（列表接口不返回，详情接口返回） */
    private String content;
    private LocalDateTime createdTime;
    private LocalDateTime updatedTime;
}
