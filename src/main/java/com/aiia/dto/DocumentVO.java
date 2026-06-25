package com.aiia.dto;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 文档列表响应 VO
 */
@Data
@Builder
public class DocumentVO {

    private Long id;
    private Long userId;
    private String title;
    private String fileName;
    private String fileType;
    private Long fileSize;
    private Integer status;       // 1=处理中, 2=完成, 3=失败
    private Integer chunkCount;
    private LocalDateTime createdTime;
}
