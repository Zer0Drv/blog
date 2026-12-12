package com.zer0drv.blog.config;

import com.zer0drv.blog.common.util.IpUtils;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

/** 匿名退订不使用会话，所有请求（含无效输入）按来源在多实例间共享预算。 */
@Component
@Order(Ordered.LOWEST_PRECEDENCE - 1)
@RequiredArgsConstructor
public class UnsubscribeRateLimitFilter extends OncePerRequestFilter {
    static final String PATH = "/subscriptions/unsubscribe";
    private static final RedisScript<Long> COUNT = RedisScript.of("""
            local n = redis.call('incr', KEYS[1])
            if n == 1 then redis.call('expire', KEYS[1], 60) end
            return n
            """, Long.class);

    private final StringRedisTemplate redis;

    static boolean matches(HttpServletRequest request) {
        return "POST".equals(request.getMethod())
                && (request.getContextPath() + PATH).equals(request.getRequestURI());
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !matches(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Long count;
        try {
            count = redis.execute(COUNT, List.of("blog:unsubscribe:ip:" + IpUtils.clientIp(request)));
        } catch (DataAccessException unavailable) {
            count = null;
        }
        if (count == null || count > 60) {
            response.setStatus(count == null ? 503 : 429);
            response.setHeader("Retry-After", "60");
            response.setContentType("application/json;charset=UTF-8");
            response.getWriter().write(count == null
                    ? "{\"code\":\"50300\",\"message\":\"服务暂不可用，请稍后再试\",\"data\":null}"
                    : "{\"code\":\"42900\",\"message\":\"请求过于频繁，请稍后再试\",\"data\":null}");
            return;
        }
        chain.doFilter(request, response);
    }
}
