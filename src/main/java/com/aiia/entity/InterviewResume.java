package com.aiia.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 面试-简历绑定关系 — 对应 interview_resume 表
 */
@Data
@TableName("interview_resume")
public class InterviewResume {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 面试会话ID */
    private Long recordId;

    /** 使用的简历文档ID */
    private Long documentId;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdTime;
}
