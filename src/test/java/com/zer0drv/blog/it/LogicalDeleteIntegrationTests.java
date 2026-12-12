package com.zer0drv.blog.it;

import com.zer0drv.blog.admin.service.SensitiveWordService;
import com.zer0drv.blog.tag.api.TagCatalog;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

class LogicalDeleteIntegrationTests extends IntegrationTestSupport {
    @Autowired private SensitiveWordService words;
    @Autowired private TagCatalog tags;

    @Test
    void h2InheritsTheMainLogicalDeleteConfiguration(@Autowired Environment environment) {
        assertTrue(environment.matchesProfiles("test"));
        assertFalse(environment.matchesProfiles("dev"));
        assertEquals("deleted", environment.getRequiredProperty("mybatis-plus.global-config.db-config.logic-delete-field"));
        assertEquals("1", environment.getRequiredProperty("mybatis-plus.global-config.db-config.logic-delete-value"));
        assertEquals("0", environment.getRequiredProperty("mybatis-plus.global-config.db-config.logic-not-delete-value"));
    }

    @Test
    void recreateAndImportRestoreTagWithoutLinkingOldArticles() throws Exception {
        String username = unique("tag_author_");
        long author = seedUser(username, "标签作者", "AUTHOR");
        String auth = bearerOf(username);
        String name = unique("标签");
        String json = objectMapper.writeValueAsString(Map.of("name", name));
        var result = mockMvc.perform(post("/tags").header(HttpHeaders.AUTHORIZATION, auth)
                        .contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(jsonPath("$.code").value("200")).andReturn();
        long id = objectMapper.readTree(result.getResponse().getContentAsString()).path("data").asLong();
        long old = seedArticle(author, unique("原文章"), "DRAFT");
        jdbcTemplate.update("INSERT INTO article_tag(article_id, tag_id) VALUES (?,?)", old, id);
        mockMvc.perform(delete("/tags/{id}", id).header(HttpHeaders.AUTHORIZATION, auth))
                .andExpect(jsonPath("$.code").value("200"));
        assertEquals(1, jdbcTemplate.queryForObject("SELECT deleted FROM tag WHERE id=?", Integer.class, id));
        mockMvc.perform(post("/tags").header(HttpHeaders.AUTHORIZATION, auth)
                        .contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(jsonPath("$.code").value("200")).andExpect(jsonPath("$.data").value(id));
        mockMvc.perform(post("/tags").header(HttpHeaders.AUTHORIZATION, auth)
                        .contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(jsonPath("$.code").value("40035"));
        assertEquals(0, jdbcTemplate.queryForObject("SELECT count(*) FROM article_tag WHERE tag_id=?", Integer.class, id));

        mockMvc.perform(delete("/tags/{id}", id).header(HttpHeaders.AUTHORIZATION, auth))
                .andExpect(jsonPath("$.code").value("200"));
        String md = "---\ntitle: 恢复标签\ntags: [" + name + "]\n---\n\n正文";
        var file = new MockMultipartFile("file", "post.md", "text/markdown", md.getBytes(StandardCharsets.UTF_8));
        var imported = mockMvc.perform(multipart("/articles/import").file(file).header(HttpHeaders.AUTHORIZATION, auth))
                .andExpect(jsonPath("$.code").value("200")).andReturn();
        long draft = objectMapper.readTree(imported.getResponse().getContentAsString())
                .path("data").path("imported").path(0).path("id").asLong();
        assertEquals(id, jdbcTemplate.queryForObject("""
                SELECT t.id FROM tag t JOIN article_tag atg ON t.id=atg.tag_id
                WHERE atg.article_id=? AND t.deleted=0
                """, Long.class, draft));
    }

    @Test
    void restoringSensitiveWordIsIdempotentAndInvalidatesCache() {
        String key = unique("词条");
        words.add(key);
        long id = jdbcTemplate.queryForObject("SELECT id FROM sensitive_word WHERE word=?", Long.class, key);
        assertTrue(words.containsSensitiveWord(key));
        words.delete(id);
        assertEquals(1, jdbcTemplate.queryForObject("SELECT deleted FROM sensitive_word WHERE id=?", Integer.class, id));
        assertFalse(words.containsSensitiveWord(key));
        words.add(" " + key + " ");
        words.add(key);
        assertTrue(words.containsSensitiveWord(key));
        assertEquals(id, jdbcTemplate.queryForObject("SELECT id FROM sensitive_word WHERE word=? AND deleted=0", Long.class, key));
    }

    @Test
    void concurrentImportsResolveToOneTag() throws Exception {
        String name = unique("并发标签");
        var start = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<Long> resolve = () -> {
                start.await(5, TimeUnit.SECONDS);
                return tags.resolveForImport(name);
            };
            var first = pool.submit(resolve);
            var second = pool.submit(resolve);
            assertEquals(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
        }
        assertEquals(1, jdbcTemplate.queryForObject("SELECT count(*) FROM tag WHERE name=? AND deleted=0", Integer.class, name));
    }
}
