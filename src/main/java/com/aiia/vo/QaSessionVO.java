package com.aiia.vo;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * Q&A 会话列表项
 */
@Data
@Builder
public class QaSessionVO {

    private Long id;
    private String title;
    private int messageCount;
    private LocalDateTime createdTime;
    private LocalDateTime updatedTime;
}
