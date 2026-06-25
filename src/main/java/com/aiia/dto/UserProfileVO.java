package com.aiia.dto;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 用户个人信息 VO
 */
@Data
@Builder
public class UserProfileVO {

    private Long userId;
    private String email;
    private String nickname;
    private LocalDateTime lastLoginTime;
    private LocalDateTime createdTime;
}
