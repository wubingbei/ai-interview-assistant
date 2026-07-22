package com.aiia.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 创建面试请求
 */
@Data
public class CreateInterviewRequest {

    /** 用户ID */
    @NotNull(message = "用户ID不能为空")
    private Long userId;

    /** 岗位名称 */
    @NotBlank(message = "岗位名称不能为空")
    private String jdTitle;

    /** 岗位JD详细描述 */
    @NotBlank(message = "岗位JD不能为空")
    private String jdContent;

    /** 绑定一份简历文档ID */
    @NotNull(message = "简历文档不能为空")
    private Long documentId;

    /** 面试题目数量，默认5题 */
    private Integer questionCount = 5;

    /** 面试偏好（用户自由描述：如"项目深挖为主，偏高级，压力大一点"，LLM自行理解） */
    private String preference;
}
