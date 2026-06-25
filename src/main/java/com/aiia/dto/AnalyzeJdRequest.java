package com.aiia.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * JD 解析请求
 */
@Data
public class AnalyzeJdRequest {

    @NotBlank(message = "JD内容不能为空")
    private String content;
}
