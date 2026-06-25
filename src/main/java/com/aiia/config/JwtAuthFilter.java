package com.aiia.config;

import com.aiia.utils.JwtUtil;
import jakarta.servlet.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.util.AntPathMatcher;

import java.io.IOException;
import java.util.Set;

/**
 * JWT 鉴权过滤器：从 Authorization header 提取 Bearer token，
 * 校验后将 userId 写入 request attribute，后续 Controller 可直接读取。
 */
@Slf4j
@Component
@Order(1)
@RequiredArgsConstructor
public class JwtAuthFilter implements Filter {

    private final JwtUtil jwtUtil;
    private static final AntPathMatcher matcher = new AntPathMatcher();

    private static final Set<String> PUBLIC_PATHS = Set.of(
            "/api/user/send-code",
            "/api/user/login",
            "/api/user/register"
    );

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        HttpServletRequest req = (HttpServletRequest) request;
        HttpServletResponse res = (HttpServletResponse) response;

        String path = req.getRequestURI();

        for (String publicPath : PUBLIC_PATHS) {
            if (matcher.match(publicPath, path)) {
                chain.doFilter(request, response);
                return;
            }
        }

        // 仅拦截 /api/* 路径
        if (!path.startsWith("/api/")) {
            chain.doFilter(request, response);
            return;
        }

        String authHeader = req.getHeader("Authorization");
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            res.setStatus(401);
            res.setContentType("application/json;charset=UTF-8");
            res.getWriter().write("{\"code\":401,\"message\":\"未登录\"}");
            return;
        }

        String token = authHeader.substring(7);
        Long userId = jwtUtil.getUserId(token);
        if (userId == null) {
            res.setStatus(401);
            res.setContentType("application/json;charset=UTF-8");
            res.getWriter().write("{\"code\":401,\"message\":\"token无效或已过期\"}");
            return;
        }

        req.setAttribute("userId", userId);
        chain.doFilter(request, response);
    }
}
