package com.aiia.dto;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 简历 AI 解析结果
 */
@Data
@Builder
public class AnalyzeResumeVO {

    /** 姓名 */
    private String name;

    /** 邮箱 */
    private String email;

    /** 电话 */
    private String phone;

    /** 学历 */
    private String education;

    /** 技术栈 */
    private List<String> skills;

    /** 工作经历 */
    private List<WorkExperience> experiences;

    /** 项目经历 */
    private List<ProjectExperience> projects;

    /** 解析时间（来自缓存） */
    private LocalDateTime createdTime;

    @Data
    @Builder
    public static class WorkExperience {
        private String company;
        private String position;
        private String duration;
        private String description;
    }

    @Data
    @Builder
    public static class ProjectExperience {
        private String name;
        private String role;
        private String description;
    }
}
