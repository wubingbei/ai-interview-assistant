package com.aiia.dto;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 面试列表项 VO
 */
@Data
@Builder
public class InterviewListItemVO {

    private Long id;
    private String jdTitle;
    private Integer status;          // 0=进行中, 1=已结束
    private Integer totalScore;
    private Integer questionCount;
    private LocalDateTime createdTime;
}
