package com.aiia.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 修改昵称请求
 */
@Data
public class UpdateProfileRequest {

    @NotBlank(message = "昵称不能为空")
    private String nickname;
}
