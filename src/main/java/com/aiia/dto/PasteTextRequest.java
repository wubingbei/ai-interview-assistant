package com.aiia.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 粘贴简历文本请求
 */
@Data
public class PasteTextRequest {

    @NotBlank(message = "简历标题不能为空")
    private String title;

    @NotBlank(message = "简历内容不能为空")
    private String content;
}
