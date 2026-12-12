package com.zer0drv.blog.it;

import com.zer0drv.blog.admin.service.SensitiveWordService;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.ObjectMapper;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.concurrent.atomic.AtomicLong;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 接口级集成测试基类：@SpringBootTest + MockMvc 打真实 HTTP 路由
 * （安全链 / 参数校验 / 序列化 / 权限全部真实生效），H2 内存库替代 MySQL。
 * 测试环境无 Redis / 邮件服务：StringRedisTemplate 以深桩 Mock 顶替（读一律返回 null，
 * 即验证码未达频率阈值直接放行、JWT 黑名单未命中），用户一律 SQL 预置（注册走邮箱验证码不可测）。
 * 隔离方式：每个测试方法自建数据 + 全局自增序号保证用户名 / 标题唯一，不依赖事务回滚。
 *
 * @author Yoruhaki
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(IntegrationTestSupport.RedisStubConfiguration.class)
public abstract class IntegrationTestSupport {

    /**
     * 测试用户统一明文密码
     */
    protected static final String TEST_PASSWORD = "It-passw0rd";

    /**
     * 上述明文对应的 BCrypt 哈希（全 JVM 只算一次，避免慢哈希拖慢套件）
     */
    protected static final String TEST_PASSWORD_HASH = new BCryptPasswordEncoder().encode(TEST_PASSWORD);

    /**
     * 唯一名序号：共享 H2 库（DB_CLOSE_DELAY=-1）下保证各测试数据互不干扰
     */
    private static final AtomicLong SEQ = new AtomicLong();

    @Autowired
    protected MockMvc mockMvc;

    @Autowired
    protected JdbcTemplate jdbcTemplate;

    @Autowired
    private SensitiveWordService sensitiveWordService;

    /**
     * Boot 4 为 Jackson 3（tools.jackson），直接注入容器自动装配的 ObjectMapper
     */
    @Autowired
    protected ObjectMapper objectMapper;

    /** Explicitly opt old HTTP scenarios into the editing revision contract. */
    protected org.springframework.test.web.servlet.request.RequestPostProcessor editRevision(long articleId) {
        return request -> {
            var body = (tools.jackson.databind.node.ObjectNode) objectMapper.readTree(request.getContentAsByteArray());
            body.put("editRevision", jdbcTemplate.queryForObject("SELECT edit_revision FROM article WHERE id=?", Long.class, articleId));
            request.setContent(objectMapper.writeValueAsBytes(body));
            return request;
        };
    }

    protected String revision(long articleId) {
        return jdbcTemplate.queryForObject("SELECT edit_revision FROM article WHERE id=?", Long.class, articleId).toString();
    }

    protected void publishWorkingCopy(long id, String bearer) throws Exception {
        var editing = mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/articles/{id}/editing", id)
                .header(HttpHeaders.AUTHORIZATION, bearer)).andReturn();
        var body = (tools.jackson.databind.node.ObjectNode) objectMapper.readTree(editing.getResponse().getContentAsString()).path("data");
        var tagIds = body.putArray("tagIds");
        body.path("tags").forEach(tag -> tagIds.add(tag.path("id").asLong()));
        mockMvc.perform(post("/articles/{id}/publish", id).header(HttpHeaders.AUTHORIZATION, bearer)
                .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsBytes(body)))
                .andExpect(jsonPath("$.code").value("200"));
    }

    /**
     * Redis 顶替配置：深桩让所有读操作返回 null、写操作静默成功。
     * 覆盖：验证码频率计数（未达阈值放行）、JWT 黑名单校验（未命中）、邮箱验证码（本套件不触达）。
     */
    @TestConfiguration
    static class RedisStubConfiguration {

        @Bean
        @Primary
        StringRedisTemplate stringRedisTemplate() {
            return Mockito.mock(StringRedisTemplate.class, Mockito.RETURNS_DEEP_STUBS);
        }
    }

    /**
     * 生成全局唯一名称（用于用户名 / 标题 / 敏感词等）
     */
    protected static String unique(String prefix) {
        return prefix + SEQ.incrementAndGet();
    }

    /**
     * Authorization: Bearer 请求头
     */
    protected static String bearer(String token) {
        return "Bearer " + token;
    }

    /**
     * 预置用户并返回 id（邮箱取 username@it.local 满足 uk_email 唯一约束）
     */
    protected long seedUser(String username, String nickname, String role) {
        jdbcTemplate.update(
                "INSERT INTO `user` (username, password, email, nickname, role, status) VALUES (?,?,?,?,?,0)",
                username, TEST_PASSWORD_HASH, username + "@it.local", nickname, role);
        return jdbcTemplate.queryForObject("SELECT id FROM `user` WHERE username = ?", Long.class, username);
    }

    /**
     * 预置根分类并返回 id
     */
    protected long seedCategory(String name) {
        jdbcTemplate.update("INSERT INTO category (name, parent_id, sort) VALUES (?,0,0)", name);
        return jdbcTemplate.queryForObject("SELECT id FROM category WHERE name = ?", Long.class, name);
    }

    /**
     * 预置标签并返回 id
     */
    protected long seedTag(String name) {
        jdbcTemplate.update("INSERT INTO tag (name) VALUES (?)", name);
        return jdbcTemplate.queryForObject("SELECT id FROM tag WHERE name = ?", Long.class, name);
    }

    /**
     * 预置文章并返回 id；status 为 PUBLISHED 时写发布时间
     * （截断到秒：H2/MySQL DATETIME 精度为秒且会四舍五入，带纳秒的时间可能进位到未来，
     * 使 P0 的 publish_time <= now 可见性谓词把刚预置的文章误判为「定时中」）
     */
    protected long seedArticle(long authorId, String title, String status) {
        Timestamp publishTime = "PUBLISHED".equals(status)
                ? Timestamp.valueOf(LocalDateTime.now().withNano(0)) : null;
        jdbcTemplate.update(
                "INSERT INTO article (title, summary, content, editor_type, cover, author_id, status, publish_time)"
                        + " VALUES (?,?,?,?,?,?,?,?)",
                title, title, title + "正文", "MARKDOWN", "", authorId, status, publishTime);
        return jdbcTemplate.queryForObject("SELECT id FROM article WHERE title = ?", Long.class, title);
    }

    /**
     * 通过业务服务预置敏感词，同时使词表缓存失效。
     */
    protected void seedSensitiveWord(String word) {
        sensitiveWordService.add(word);
    }

    /**
     * 真实走 POST /auth/login 换取 JWT（安全链与签发逻辑全程真实生效）
     */
    protected String login(String username, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("200"))
                .andReturn();
        org.junit.jupiter.api.Assertions.assertFalse(objectMapper.readTree(result.getResponse().getContentAsString())
                .path("data").has("access_token"));
        var cookie = result.getResponse().getCookie("AUTH_TOKEN");
        org.junit.jupiter.api.Assertions.assertNotNull(cookie);
        org.junit.jupiter.api.Assertions.assertTrue(cookie.isHttpOnly());
        return cookie.getValue();
    }

    /** 模拟 Redis 单次执行的验证码比对。完整脚本行为由 InfrastructureRealIT 验证。 */
    protected static void mockEmailCode(StringRedisTemplate redis, String scene, String email, String code) {
        var keys = java.util.List.of("blog:email-code:" + scene + ":" + email, "blog:email-code:fail:" + scene + ":" + email);
        Mockito.when(redis.execute(Mockito.<org.springframework.data.redis.core.script.RedisScript<Long>>any(),
                Mockito.eq(keys), Mockito.eq(code), Mockito.eq("600"), Mockito.eq("5"))).thenReturn(1L, 0L);
    }

    /**
     * 以指定用户身份登录并返回 Bearer 头值
     */
    protected String bearerOf(String username) throws Exception {
        return bearer(login(username, TEST_PASSWORD));
    }

    /**
     * 构造 Authorization 头
     */
    protected static HttpHeaders authHeaders(String bearerValue) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.AUTHORIZATION, bearerValue);
        return headers;
    }
}
