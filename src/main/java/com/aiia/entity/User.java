package com.aiia.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 用户实体 — 对应 user 表
 */
@Data
@TableName("user")
public class User {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 邮箱（登录账号） */
    private String email;

    /** BCrypt 加密密码 */
    private String password;

    /** 用户昵称 */
    private String nickname;

    /** 账号状态: 0=禁用, 1=正常 */
    private Integer status;

    /** 逻辑删除: 0=未删, 1=已删 */
    @TableLogic
    private Integer isDeleted;

    /** 最后登录时间 */
    private LocalDateTime lastLoginTime;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updatedTime;
}
