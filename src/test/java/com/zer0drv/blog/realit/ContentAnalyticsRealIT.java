package com.zer0drv.blog.realit;

import com.zer0drv.blog.analytics.ContentAnalyticsWriter;
import com.zer0drv.blog.auth.service.TokenService;
import io.minio.MinioClient;
import io.minio.RemoveBucketArgs;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.stream.StreamSupport;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.config.location=classpath:/application-real-it.yaml")
@ContextConfiguration(initializers = RealInfrastructureSafety.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ContentAnalyticsRealIT {

    private static final String RUN = UUID.randomUUID().toString().replace("-", "");
    private static final String BUCKET = "blog-it-" + RUN;
    private static final String EMPTY_TERM = "雪原黑鹭观测日志";
    private static final String RARE_TERM = "蓝松果修理工坊";
    private static final String SECRET_TERM = "password example";
    private static final String INSERT_ARTICLE = """
            INSERT INTO article(title, content, editor_type, author_id, status, visibility, publish_time)
            VALUES (?, '内容统计测试正文', 'MARKDOWN', ?, 'PUBLISHED', ?, '2020-01-01 00:00:00')
            """;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    @LocalServerPort private int port;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper json;
    @Autowired private TokenService tokens;
    @Autowired private StringRedisTemplate redis;
    @Autowired private MinioClient minio;
    @Autowired private ContentAnalyticsWriter writer;
    private Account author;
    private Account admin;
    private LocalDate today;

    @DynamicPropertySource
    static void isolate(DynamicPropertyRegistry registry) {
        registry.add("blog.totp.encryption-key", () -> "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=");
        registry.add("blog.minio.bucket", () -> BUCKET);
        registry.add("blog.upload-dir", () -> Path.of("target", "real-it-uploads", RUN).toAbsolutePath().toString());
    }

    @BeforeEach
    void createAccounts() {
        author = account("AUTHOR");
        admin = account("ADMIN");
        today = LocalDate.now(ZoneOffset.UTC);
    }

    @AfterEach
    void removeOwnedFixtures() {
        jdbc.update("DELETE FROM content_analytics_search_day WHERE term IN (?, ?, ?)", EMPTY_TERM, RARE_TERM, SECRET_TERM);
        jdbc.update("DELETE FROM content_analytics_view_day WHERE article_id IN (SELECT id FROM article WHERE author_id=?)", author.id());
        jdbc.update("DELETE FROM article WHERE author_id=?", author.id());
        for (Account account : List.of(author, admin)) {
            jdbc.update("DELETE FROM `user` WHERE id=? AND username=?", account.id(), account.username());
            redis.delete("blog:user-tokens:" + account.id());
        }
    }

    @AfterAll
    void removeRunBucket() throws Exception {
        try {
            minio.removeBucket(RemoveBucketArgs.builder().bucket(BUCKET).build());
        } finally {
            http.close();
        }
    }

    @Test
    void capturesPublicViewsAndSafeEmptyTermsThenRechecksVisibilityAtRead() throws Exception {
        long article = createArticle("公开文章", "PUBLIC");
        long privateArticle = createArticle("私密文章", "PRIVATE");
        String range = statsPath(today.minusDays(1), today);

        assertEquals(401, request("GET", range, null, null, "Mozilla/5.0").statusCode());
        assertEquals(403, request("GET", range, null, author, "Mozilla/5.0").statusCode());
        assertEquals("UTC", report(range).path("timezone").asString());

        view(article, true, "docs.example.com", null, "Mozilla/5.0");
        view(article, false, null, null, "Mozilla/5.0");
        view(article, true, "example.com", admin, "Mozilla/5.0");
        view(article, true, "example.com", null, "Googlebot/2.1");
        view(privateArticle, true, null, null, "Mozilla/5.0");

        for (int repeat = 0; repeat < 3; repeat++) {
            search(EMPTY_TERM, "", null);
        }
        search(EMPTY_TERM, "&page=2", null);
        search(EMPTY_TERM, "", admin);
        search(RARE_TERM, "", null);
        search(SECRET_TERM, "", null);

        awaitCapture(() -> searchHits(EMPTY_TERM) >= 3L && searchHits(RARE_TERM) == 1L);
        JsonNode actual = report(range);
        assertEquals(2, actual.path("trend").size());
        assertEquals(2, valueFor(actual.path("articles"), "id", Long.toString(article)).path("views").asLong());
        assertEquals(1, valueFor(actual.path("articles"), "id", Long.toString(article)).path("uniqueArticleViews").asLong());
        assertFalse(valueFor(actual.path("articles"), "id", Long.toString(privateArticle)).isObject());
        assertEquals(1, valueFor(actual.path("sources"), "domain", "example.com").path("views").asLong());
        assertEquals(3, valueFor(actual.path("emptySearches"), "term", EMPTY_TERM).path("count").asLong());
        assertFalse(valueFor(actual.path("emptySearches"), "term", RARE_TERM).isObject());
        assertEquals(0L, jdbc.queryForObject("SELECT COUNT(*) FROM content_analytics_search_day WHERE term=?", Long.class, SECRET_TERM));

        jdbc.update("UPDATE article SET visibility='PASSWORD' WHERE id=?", article);
        JsonNode hidden = report(range);
        assertFalse(valueFor(hidden.path("articles"), "id", Long.toString(article)).isObject());
        assertEquals(actual.path("totals").path("views").asLong() - 2, hidden.path("totals").path("views").asLong());
        assertEquals(actual.path("trend").get(1).path("views").asLong() - 2, hidden.path("trend").get(1).path("views").asLong());
        assertEquals(0L, jdbc.queryForObject("SELECT COUNT(*) FROM content_analytics_view_day WHERE article_id=?", Long.class, privateArticle));

        var invalid = request("GET", statsPath(today.minusDays(90), today), null, admin, "Mozilla/5.0");
        assertNotEquals("200", json.readTree(invalid.body()).path("code").asString());
    }

    @Test
    void reportsThirtyDaysOfAggregatesAndRecordsWriteAndQueryTimings() throws Exception {
        int articleCount = 1000;
        int days = 30;
        List<Object[]> articles = new ArrayList<>(articleCount);
        for (int index = 0; index < articleCount; index++) {
            articles.add(new Object[]{"内容统计样本 " + index, author.id(), "PUBLIC"});
        }
        jdbc.batchUpdate(INSERT_ARTICLE, articles);
        List<Object[]> dailyRows = new ArrayList<>(days * 2);
        for (int day = 0; day < days; day++) {
            dailyRows.add(new Object[]{today.minusDays(day), "", 5, 3, author.id()});
            dailyRows.add(new Object[]{today.minusDays(day), "example.com", 4, 2, author.id()});
        }
        jdbc.batchUpdate("""
                INSERT INTO content_analytics_view_day(`day`, article_id, source_domain, views, unique_article_views)
                SELECT ?, id, ?, ?, ? FROM article WHERE author_id=?
                """, dailyRows);

        long sampledArticle = jdbc.queryForObject("SELECT MIN(id) FROM article WHERE author_id=?", Long.class, author.id());
        String range = statsPath(today.minusDays(days - 1), today);
        writer.recordView(today, sampledArticle, false, null);
        assertEquals(days * 9 + 1, valueFor(report(range).path("articles"), "id", Long.toString(sampledArticle)).path("views").asLong());

        List<Double> writes = new ArrayList<>();
        for (int repeat = 0; repeat < 40; repeat++) {
            long start = System.nanoTime();
            writer.recordView(today, sampledArticle, false, null);
            writes.add((System.nanoTime() - start) / 1_000_000.0);
        }

        List<Double> queries = new ArrayList<>();
        for (int repeat = 0; repeat < 7; repeat++) {
            long start = System.nanoTime();
            JsonNode report = report(range);
            queries.add((System.nanoTime() - start) / 1_000_000.0);
            assertEquals(days, report.path("trend").size());
            assertEquals(20, report.path("articles").size());
            assertEquals(days * 9 + 41, valueFor(report.path("articles"), "id", Long.toString(sampledArticle)).path("views").asLong());
        }

        Path evidence = Path.of("target", "real-it-reports", "content-analytics-benchmark.json");
        Files.createDirectories(evidence.getParent());
        Files.writeString(evidence, json.writeValueAsString(Map.of("articles", articleCount, "days", days,
                "dailyRows", articleCount * days * 2, "warmWriteMs", writes, "warmAdminHttpMs", queries,
                "medianWriteMs", median(writes), "medianAdminHttpMs", median(queries))));
    }

    private double median(List<Double> values) {
        return values.stream().sorted().toList().get(values.size() / 2);
    }

    private long createArticle(String title, String visibility) {
        jdbc.update(INSERT_ARTICLE, title, author.id(), visibility);
        return jdbc.queryForObject("SELECT MAX(id) FROM article WHERE author_id=?", Long.class, author.id());
    }

    private Account account(String role) {
        String username = "analytics_" + UUID.randomUUID().toString().replace("-", "");
        jdbc.update("INSERT INTO `user`(username,email,nickname,role,status) VALUES(?,?,'Analytics IT',?,0)",
                username, username + "@real-it.invalid", role);
        long id = jdbc.queryForObject("SELECT id FROM `user` WHERE username=?", Long.class, username);
        return new Account(id, username, tokens.generateToken(id, List.of("ROLE_" + role)));
    }

    private String statsPath(LocalDate from, LocalDate to) {
        return "/admin/stats/content?from=" + from + "&to=" + to;
    }

    private void view(long articleId, boolean unique, String referrer, Account actor, String userAgent) throws Exception {
        Object payload = referrer == null ? Map.of("firstToday", unique) : Map.of("firstToday", unique, "referrer", referrer);
        var response = request("POST", "/articles/" + articleId + "/analytics-view", payload, actor, userAgent);
        assertEquals(204, response.statusCode(), response::body);
    }

    private void search(String term, String extra, Account actor) throws Exception {
        String path = "/articles/search?keyword=" + URLEncoder.encode(term, StandardCharsets.UTF_8) + extra;
        var response = request("GET", path, null, actor, "Mozilla/5.0");
        assertEquals("200", json.readTree(response.body()).path("code").asString(), response::body);
    }

    private JsonNode report(String path) throws Exception {
        var response = request("GET", path, null, admin, "Mozilla/5.0");
        JsonNode result = json.readTree(response.body());
        assertEquals("200", result.path("code").asString(), response::body);
        return result.path("data");
    }

    private long searchHits(String term) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(hits), 0) FROM content_analytics_search_day WHERE term=?", Long.class, term);
    }

    private JsonNode valueFor(JsonNode rows, String key, String value) {
        return StreamSupport.stream(rows.spliterator(), false)
                .filter(row -> value.equals(row.path(key).asString())).findFirst().orElse(json.missingNode());
    }

    private void awaitCapture(BooleanSupplier ready) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(8).toNanos();
        while (System.nanoTime() < deadline) {
            if (ready.getAsBoolean()) return;
            Thread.sleep(80);
        }
        assertTrue(ready.getAsBoolean(), "Analytics sample did not reach MySQL");
    }

    private HttpResponse<String> request(String method, String path, Object payload, Account actor, String userAgent) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(15))
                .header("X-Requested-With", "XMLHttpRequest").header("User-Agent", userAgent);
        if (actor != null) request.header("Authorization", "Bearer " + actor.token());
        var body = payload == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(payload));
        if (payload != null) request.header("Content-Type", "application/json");
        return http.send(request.method(method, body).build(), HttpResponse.BodyHandlers.ofString());
    }

    private record Account(long id, String username, String token) { }
}
