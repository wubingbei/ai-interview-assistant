package com.aiia.controller;

import com.aiia.dto.ChangePasswordRequest;
import com.aiia.dto.LoginRequest;
import com.aiia.dto.LoginResponse;
import com.aiia.dto.RegisterRequest;
import com.aiia.dto.SendCodeRequest;
import com.aiia.dto.UpdateProfileRequest;
import com.aiia.vo.UserProfileVO;
import com.aiia.response.Result;
import com.aiia.service.UserService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

/**
 * 用户接口
 */
@Slf4j
@RestController
@RequestMapping("/api/user")
@RequiredArgsConstructor
public class UserController {

    private final UserService userService;
    private final HttpServletRequest request;

    private Long getUserId() {
        return (Long) request.getAttribute("userId");
    }

    /** 注册 */
    @PostMapping("/register")
    public Result<LoginResponse> register(@Valid @RequestBody RegisterRequest req) {
        log.info("注册请求: email={}", req.getEmail());
        return Result.ok(userService.register(req.getEmail(), req.getPassword(), req.getNickname()));
    }

    /** 登录 */
    @PostMapping("/login")
    public Result<LoginResponse> login(@Valid @RequestBody LoginRequest req) {
        log.info("登录请求: email={}", req.getEmail());
        return Result.ok(userService.login(req.getEmail(), req.getPassword(), req.getCode()));
    }

    /** 发送邮箱验证码 */
    @PostMapping("/send-code")
    public Result<String> sendCode(@Valid @RequestBody SendCodeRequest req) {
        userService.sendVerifyCode(req.getEmail());
        return Result.ok("验证码已发送，请查收邮件");
    }

    /** 获取个人信息 */
    @GetMapping("/profile")
    public Result<UserProfileVO> getProfile() {
        return Result.ok(userService.getProfile(getUserId()));
    }

    /** 修改昵称 */
    @PutMapping("/profile")
    public Result<LoginResponse> updateProfile(@Valid @RequestBody UpdateProfileRequest req) {
        log.info("更新昵称: userId={}, nickname={}", getUserId(), req.getNickname());
        return Result.ok(userService.updateProfile(getUserId(), req.getNickname()));
    }

    /** 修改密码 */
    @PutMapping("/password")
    public Result<Void> changePassword(@Valid @RequestBody ChangePasswordRequest req) {
        log.info("修改密码: userId={}", getUserId());
        userService.changePassword(getUserId(), req.getOldPassword(), req.getNewPassword());
        return Result.ok();
    }

    /** 注销账户（需密码确认，删除用户及所有关联数据） */
    @DeleteMapping("/account")
    public Result<Void> deleteAccount(@RequestParam String password) {
        log.info("用户申请注销: userId={}", getUserId());
        userService.deleteAccount(getUserId(), password);
        return Result.ok();
    }
}
