package com.aiia.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 简历AI解析缓存 — 对应 resume_analysis 表
 * <p>解析一次后持久化，下次直接查库，避免重复调用LLM</p>
 */
@Data
@TableName("resume_analysis")
public class ResumeAnalysis {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 关联的简历文档ID */
    private Long documentId;

    /** 姓名 */
    private String name;

    /** 邮箱 */
    private String email;

    /** 电话 */
    private String phone;

    /** 最高学历 */
    private String education;

    /** 技能列表（JSON数组字符串） */
    private String skills;

    /** 工作经历（JSON数组字符串） */
    private String experiences;

    /** 项目经历（JSON数组字符串） */
    private String projects;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updatedTime;
}
