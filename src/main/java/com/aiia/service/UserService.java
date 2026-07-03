package com.aiia.service;

import com.aiia.dto.LoginResponse;
import com.aiia.dto.UserProfileVO;

/**
 * 用户服务接口
 */
public interface UserService {

    LoginResponse register(String email, String password, String nickname);

    LoginResponse login(String email, String password, String code);

    void sendVerifyCode(String email);

    /** 更新昵称 */
    LoginResponse updateProfile(Long userId, String nickname);

    /** 修改密码 */
    void changePassword(Long userId, String oldPassword, String newPassword);

    /** 获取个人信息 */
    UserProfileVO getProfile(Long userId);

    /** 注销账户（密码确认后删除用户及所有关联数据） */
    void deleteAccount(Long userId, String password);
}
