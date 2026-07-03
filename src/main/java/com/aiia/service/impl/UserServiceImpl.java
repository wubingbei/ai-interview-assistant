package com.aiia.service.impl;

import com.aiia.utils.JwtUtil;
import com.aiia.constant.PromptTemplates;
import com.aiia.dto.LoginResponse;
import com.aiia.dto.UserProfileVO;
import com.aiia.entity.User;
import com.aiia.exception.BusinessException;
import com.aiia.mapper.UserMapper;
import com.aiia.mapper.QuestionBankMapper;
import com.aiia.mapper.InterviewChatMapper;
import com.aiia.mapper.InterviewRecordMapper;
import com.aiia.mapper.DocumentMapper;
import com.aiia.mapper.ChunkMapper;
import com.aiia.response.ResultCode;
import com.aiia.service.UserService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service
@RequiredArgsConstructor
public class UserServiceImpl implements UserService {

    private final UserMapper userMapper;
    private final QuestionBankMapper questionBankMapper;
    private final InterviewChatMapper chatMapper;
    private final InterviewRecordMapper recordMapper;
    private final DocumentMapper documentMapper;
    private final ChunkMapper chunkMapper;
    private final StringRedisTemplate redisTemplate;
    private final JwtUtil jwtUtil;
    private final JavaMailSender mailSender;
    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();

    @Value("${spring.mail.username}")
    private String mailUsername;

    private static final String VERIFY_CODE_PREFIX = "verify_code:";
    private static final String VERIFY_RATE_PREFIX = "verify_rate:";
    private static final long VERIFY_CODE_TTL = 5;
    private static final long VERIFY_RATE_TTL = 60; // 秒，发送间隔限制
    private static final String DEFAULT_NICKNAME_PREFIX = "用户";

    // ==================== 注册 ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public LoginResponse register(String email, String password, String nickname) {
        User existing = userMapper.selectOne(
                new LambdaQueryWrapper<User>().eq(User::getEmail, email));
        if (existing != null) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "该邮箱已注册");
        }

        User user = new User();
        user.setEmail(email);
        user.setPassword(passwordEncoder.encode(password));
        user.setNickname(StringUtils.hasText(nickname) ? nickname
                : DEFAULT_NICKNAME_PREFIX + UUID.randomUUID().toString().replace("-", "").substring(0, 8));
        user.setStatus(1);
        userMapper.insert(user);

        String token = jwtUtil.generate(user.getId(), user.getEmail());
        log.info("用户注册成功: email={}, userId={}", email, user.getId());
        return buildResponse(user, token);
    }

    // ==================== 登录 ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public LoginResponse login(String email, String password, String code) {
        boolean hasPassword = StringUtils.hasText(password);
        boolean hasCode = StringUtils.hasText(code);

        if (!hasPassword && !hasCode) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "请填写密码或验证码");
        }

        User user = userMapper.selectOne(
                new LambdaQueryWrapper<User>().eq(User::getEmail, email));
        if (user == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "邮箱未注册");
        }
        if (user.getStatus() != null && user.getStatus() == 0) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "账号已被禁用");
        }

        if (hasCode) {
            String key = VERIFY_CODE_PREFIX + email;
            String cachedCode = redisTemplate.opsForValue().get(key);
            if (cachedCode == null) {
                throw new BusinessException(ResultCode.PARAM_ERROR, "验证码已过期，请重新获取");
            }
            if (!cachedCode.equals(code)) {
                throw new BusinessException(ResultCode.PARAM_ERROR, "验证码错误");
            }
            redisTemplate.delete(key);
        }

        if (hasPassword) {
            if (!passwordEncoder.matches(password, user.getPassword())) {
                throw new BusinessException(ResultCode.PARAM_ERROR, "密码错误");
            }
        }

        user.setLastLoginTime(LocalDateTime.now());
        userMapper.updateById(user);

        String token = jwtUtil.generate(user.getId(), user.getEmail());
        log.info("用户登录成功: email={}, userId={}, mode={}",
                email, user.getId(), hasCode ? "验证码" : "密码");
        return buildResponse(user, token);
    }

    // ==================== 发送验证码 ====================

    @Override
    public void sendVerifyCode(String email) {
        // 频率限制：同一邮箱 60 秒内不可重复发送
        String rateKey = VERIFY_RATE_PREFIX + email;
        if (redisTemplate.hasKey(rateKey)) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "验证码已发送，请60秒后重试");
        }

        String code = String.format("%06d", ThreadLocalRandom.current().nextInt(0, 1_000_000));
        String key = VERIFY_CODE_PREFIX + email;
        redisTemplate.opsForValue().set(key, code, VERIFY_CODE_TTL, TimeUnit.MINUTES);
        redisTemplate.opsForValue().set(rateKey, "1", VERIFY_RATE_TTL, TimeUnit.SECONDS);

        try {
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");
            helper.setFrom(mailUsername);
            helper.setTo(email);
            helper.setSubject(PromptTemplates.EMAIL_SUBJECT);
            helper.setText(buildEmailHtml(code), true);
            mailSender.send(message);
            log.info("验证码邮件已发送: email={}", email);
        } catch (MessagingException e) {
            log.error("验证码邮件发送失败: email={}", email, e);
            throw new BusinessException(ResultCode.SYSTEM_ERROR, "验证码发送失败，请稍后重试");
        }
    }

    /** 构建验证码邮件 HTML */
    private String buildEmailHtml(String code) {
        return PromptTemplates.EMAIL_HTML_TEMPLATE.formatted(code, VERIFY_CODE_TTL);
    }

    // ==================== 更新昵称 ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public LoginResponse updateProfile(Long userId, String nickname) {
        User user = userMapper.selectById(userId);
        if (user == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "用户不存在");
        }
        user.setNickname(nickname);
        userMapper.updateById(user);
        log.info("用户更新昵称: userId={}, nickname={}", userId, nickname);
        return buildResponse(user, null);
    }

    // ==================== 修改密码 ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void changePassword(Long userId, String oldPassword, String newPassword) {
        User user = userMapper.selectById(userId);
        if (user == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "用户不存在");
        }
        if (!passwordEncoder.matches(oldPassword, user.getPassword())) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "旧密码不正确");
        }
        user.setPassword(passwordEncoder.encode(newPassword));
        userMapper.updateById(user);
        log.info("用户修改密码: userId={}", userId);
    }

    // ==================== 注销账户 ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteAccount(Long userId, String password) {
        User user = userMapper.selectById(userId);
        if (user == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "用户不存在");
        }
        if (!passwordEncoder.matches(password, user.getPassword())) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "密码错误，无法注销账户");
        }

        // 1. 删除题库（逻辑删除）
        questionBankMapper.delete(new LambdaQueryWrapper<com.aiia.entity.QuestionBank>()
                .eq(com.aiia.entity.QuestionBank::getUserId, userId));

        // 2. 删除面试相关：先查记录ID，再删对话，再删记录
        java.util.List<com.aiia.entity.InterviewRecord> records = recordMapper.selectList(
                new LambdaQueryWrapper<com.aiia.entity.InterviewRecord>()
                        .eq(com.aiia.entity.InterviewRecord::getUserId, userId));
        for (com.aiia.entity.InterviewRecord record : records) {
            chatMapper.delete(new LambdaQueryWrapper<com.aiia.entity.InterviewChat>()
                    .eq(com.aiia.entity.InterviewChat::getRecordId, record.getId()));
        }
        recordMapper.delete(new LambdaQueryWrapper<com.aiia.entity.InterviewRecord>()
                .eq(com.aiia.entity.InterviewRecord::getUserId, userId));

        // 3. 删除文档及切片：先查文档ID，再删切片，再删文档
        java.util.List<com.aiia.entity.Document> docs = documentMapper.selectList(
                new LambdaQueryWrapper<com.aiia.entity.Document>()
                        .eq(com.aiia.entity.Document::getUserId, userId));
        for (com.aiia.entity.Document doc : docs) {
            chunkMapper.delete(new LambdaQueryWrapper<com.aiia.entity.Chunk>()
                    .eq(com.aiia.entity.Chunk::getDocumentId, doc.getId()));
        }
        documentMapper.delete(new LambdaQueryWrapper<com.aiia.entity.Document>()
                .eq(com.aiia.entity.Document::getUserId, userId));

        // 4. 删除用户本身
        userMapper.deleteById(userId);

        log.info("用户已注销: userId={}, email={}", userId, user.getEmail());
    }

    // ==================== 获取个人信息 ====================

    @Override
    public UserProfileVO getProfile(Long userId) {
        User user = userMapper.selectById(userId);
        if (user == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "用户不存在");
        }
        return UserProfileVO.builder()
                .userId(user.getId())
                .email(user.getEmail())
                .nickname(user.getNickname())
                .lastLoginTime(user.getLastLoginTime())
                .createdTime(user.getCreatedTime())
                .build();
    }

    // ==================== 私有方法 ====================

    private LoginResponse buildResponse(User user, String token) {
        return LoginResponse.builder()
                .userId(user.getId())
                .email(user.getEmail())
                .nickname(user.getNickname())
                .token(token)
                .build();
    }
}
