package com.zer0drv.blog.it;

import com.zer0drv.blog.auth.service.AuthService;
import com.zer0drv.blog.common.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@TestPropertySource(properties = "blog.auth.cookie.refresh-path=/auth/refresh")
class AuthSessionIntegrationTests extends IntegrationTestSupport {
    @Autowired AuthService auth;
    @Autowired StringRedisTemplate redis;

    @Test
    void registrationSetsOnlyCookiesAndPasswordChangeRevokesBoth() throws Exception {
        String name = unique("reg_"), email = name + "@it.local";
        mockEmailCode(redis, "register", email, "123456");
        var result = mockMvc.perform(post("/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(Map.of("username", name, "email", email,
                                "password", TEST_PASSWORD, "code", "123456"))))
                .andExpect(jsonPath("$.code").value("200"))
                .andExpect(jsonPath("$.data.access_token").doesNotExist())
                .andExpect(jsonPath("$.data.expiresIn").isNumber())
                .andExpect(cookie().httpOnly("AUTH_TOKEN", true))
                .andExpect(cookie().httpOnly("REFRESH_TOKEN", true))
                .andExpect(cookie().path("REFRESH_TOKEN", "/auth/refresh")).andReturn();
        var access = result.getResponse().getCookie("AUTH_TOKEN");
        assertNotNull(access);
        mockMvc.perform(put("/auth/password").cookie(access).contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(Map.of("oldPassword", TEST_PASSWORD, "newPassword", "Changed-123"))))
                .andExpect(jsonPath("$.code").value("200"))
                .andExpect(cookie().maxAge("AUTH_TOKEN", 0))
                .andExpect(cookie().maxAge("REFRESH_TOKEN", 0))
                .andExpect(cookie().path("REFRESH_TOKEN", "/auth/refresh"));
        mockMvc.perform(get("/auth/me").cookie(access)).andExpect(status().isUnauthorized());
        assertNotNull(login(name, "Changed-123"));
    }

    @Test
    void existingEmailDoesNotGrantAccessOrChangeBindingEvenWhenBanned() {
        String name = unique("owner_");
        long id = seedUser(name, "Owner", "SUPER_ADMIN");
        for (int status : new int[]{0, 1}) {
            jdbcTemplate.update("UPDATE `user` SET status=? WHERE id=?", status, id);
            assertThrows(BusinessException.class,
                    () -> auth.loginByGithub(id + 100000L, name, name, null, name + "@it.local"));
            assertNull(jdbcTemplate.queryForObject("SELECT github_id FROM `user` WHERE id=?", Long.class, id));
            assertEquals(0, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM user_totp WHERE user_id=?", Integer.class, id));
        }
    }

    @Test
    void passwordLoginCannotSetInitialPassword() throws Exception {
        String name = unique("existing_");
        seedUser(name, "Local", "USER");
        mockMvc.perform(put("/auth/password/initial").header(HttpHeaders.AUTHORIZATION, bearerOf(name))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"newPassword\":\"Unexpected-123\"}"))
                .andExpect(jsonPath("$.code").value("40068"));
        assertNotNull(login(name, TEST_PASSWORD));
    }
}
