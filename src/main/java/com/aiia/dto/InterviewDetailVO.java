package com.aiia.dto;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 面试详情 VO
 */
@Data
@Builder
public class InterviewDetailVO {

    /** 面试会话ID */
    private Long id;

    /** 岗位名称 */
    private String jdTitle;

    /** 岗位JD */
    private String jdContent;

    /** 状态: 0=进行中, 1=已结束 */
    private Integer status;

    /** 总题目数 */
    private Integer totalQuestions;

    /** 综合总分 */
    private Integer totalScore;

    /** 面试总结 */
    private String interviewSummary;

    /** 问答记录列表 */
    private List<ChatVO> chats;

    private LocalDateTime createdTime;
}
