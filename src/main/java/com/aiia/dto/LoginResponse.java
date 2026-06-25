package com.aiia.dto;

import lombok.Builder;
import lombok.Data;

/**
 * 登录响应
 */
@Data
@Builder
public class LoginResponse {

    /** 用户ID */
    private Long userId;

    /** 邮箱 */
    private String email;

    /** 昵称 */
    private String nickname;

    /** 登录凭证 token */
    private String token;
}
