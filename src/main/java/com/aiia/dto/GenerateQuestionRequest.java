package com.aiia.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.util.List;

/**
 * 题库生成请求
 */
@Data
public class GenerateQuestionRequest {

    @NotNull(message = "简历文档ID不能为空")
    private Long documentId;

    @NotBlank(message = "岗位名称不能为空")
    private String jdTitle;

    @NotBlank(message = "JD内容不能为空")
    private String jdContent;

    /** 生成题目数量，默认5，最大10 */
    private Integer questionCount = 5;

    /** 题目类型列表，可选值: tech/project/behavior，默认全部三种 */
    private List<String> types;
}
