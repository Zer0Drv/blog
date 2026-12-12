package com.zer0drv.blog.it;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * CSRF 头检查接口级集成测试（blog-ui#13 契约第 6 条）：开启检查后，
 * mutating 请求缺 X-Requested-With → 403；携带 → 放行；认证入口豁免。
 * （主测试 yaml 默认关闭该检查，本类用 properties 单独开启一个上下文验证。）
 *
 * @author Yoruhaki
 */
@SpringBootTest(properties = "blog.security.csrf-header-check-enabled=true")
class CsrfHeaderIntegrationTests extends IntegrationTestSupport {

    @Autowired private StringRedisTemplate redis;

    @Test
    void unsubscribeAcceptsJsonAndOneClickWithCsrfEnabledAndIgnoresStaleSession() throws Exception {
        when(redis.execute(org.mockito.ArgumentMatchers.<RedisScript<Long>>any(),
                eq(List.of("blog:unsubscribe:ip:127.0.0.1")))).thenReturn(1L, 2L, 3L, 4L);
        long id = seedUser(unique("unsubscribe_"), "订阅测试", "USER");
        for (boolean json : new boolean[] {true, false}) {
            String token = UUID.randomUUID().toString().replace("-", "");
            jdbcTemplate.update("UPDATE `user` SET article_notify_enabled=1, article_email_notify_enabled=1, "
                    + "article_unsubscribe_token=? WHERE id=?", token, id);
            var request = post("/subscriptions/unsubscribe").cookie(new Cookie("AUTH_TOKEN", "expired"));
            if (json) {
                request.contentType(MediaType.APPLICATION_JSON).content("{\"token\":\"" + token + "\"}");
            } else {
                request.contentType(MediaType.APPLICATION_FORM_URLENCODED).queryParam("token", token)
                        .formField("List-Unsubscribe", "One-Click");
            }
            mockMvc.perform(request).andExpect(status().isOk()).andExpect(jsonPath("$.code").value("200"));
            assertEquals(1, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM `user` WHERE id=? "
                    + "AND article_notify_enabled=0 AND article_email_notify_enabled=0 "
                    + "AND article_unsubscribe_token=''", Integer.class, id));
        }

        mockMvc.perform(post("/subscriptions/unsubscribe").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .queryParam("token", "a".repeat(32)).formField("List-Unsubscribe", "wrong"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/subscriptions/unsubscribe").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"bad\"}"))
                .andExpect(jsonPath("$.code").value("40023"));
    }

    @Test
    void unsubscribeRateLimitProtectsEvenMalformedPosts() throws Exception {
        when(redis.execute(org.mockito.ArgumentMatchers.<RedisScript<Long>>any(),
                eq(List.of("blog:unsubscribe:ip:192.0.2.2")))).thenReturn(61L);
        mockMvc.perform(post("/subscriptions/unsubscribe").with(request -> {
                    request.setRemoteAddr("192.0.2.2");
                    return request;
                }))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "60"))
                .andExpect(header().exists("X-Request-Id"));
    }

    @Test
    void mutatingRequestWithoutXrwHeaderReturns403() throws Exception {
        String username = unique("it_csrf_block_");
        seedUser(username, "CSRF拦截", "USER");

        mockMvc.perform(put("/users/me")
                        .header(HttpHeaders.AUTHORIZATION, bearerOf(username))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nickname\":\"拦截前昵称\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void mutatingRequestWithXrwHeaderPasses() throws Exception {
        String username = unique("it_csrf_pass_");
        seedUser(username, "CSRF放行", "USER");

        mockMvc.perform(put("/users/me")
                        .header(HttpHeaders.AUTHORIZATION, bearerOf(username))
                        .header("X-Requested-With", "XMLHttpRequest")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nickname\":\"放行后昵称\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("200"))
                .andExpect(jsonPath("$.data.nickname").value("放行后昵称"));
    }

    @Test
    void anonymousAnalyticsViewRetainsHeaderCheckAndHasAnEmptyResponse() throws Exception {
        var request = post("/articles/9223372036854775807/analytics-view")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"firstToday\":true,\"referrer\":\"example.com\"}");
        mockMvc.perform(request).andExpect(status().isForbidden());
        mockMvc.perform(request.header("X-Requested-With", "XMLHttpRequest"))
                .andExpect(status().isNoContent());
    }

    @Test
    void onlyAnExplicitOriginCanPreflightCookieAuthenticatedWrites() throws Exception {
        for (String origin : new String[]{"https://untrusted.example", "http://localhost:5173"}) {
            var result = mockMvc.perform(options("/users/me")
                    .header(HttpHeaders.ORIGIN, origin)
                    .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "PUT")
                    .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "X-Requested-With"));
            if ("http://localhost:5173".equals(origin)) {
                result.andExpect(status().isOk())
                        .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, origin))
                        .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true"));
            } else {
                result.andExpect(status().isForbidden())
                        .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
            }
        }
    }

    @Test
    void loginEntrypointIsExemptFromXrwCheck() throws Exception {
        String username = unique("it_csrf_login_");
        seedUser(username, "CSRF豁免", "USER");

        // 登录属认证入口，豁免 X-Requested-With 检查（login() 助手不带该头）
        String token = login(username, TEST_PASSWORD);
        assertFalse(token.isBlank());
    }
}
