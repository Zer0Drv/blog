package com.zer0drv.blog.it;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

class CategoryIntegrityIntegrationTests extends IntegrationTestSupport {
    private String admin;
    private long author;

    @BeforeEach
    void setupAdmin() throws Exception {
        String name = unique("cat_admin_");
        author = seedUser(name, "分类管理员", "ADMIN");
        admin = bearerOf(name);
    }

    @Test
    void rejectsSelfAndDescendantWithoutChangingTreeThenMovesBranchIntact() throws Exception {
        long a = newCategory(0), b = newCategory(a), c = newCategory(b), other = newCategory(0);
        JsonNode before = expect(get("/categories"), "200");
        for (long parent : List.of(a, b, c)) {
            expect(move(a, parent), "40023");
            assertEquals(before, expect(get("/categories"), "200"));
        }
        expect(move(a, Long.MAX_VALUE), "40031");
        expect(delete("/categories/{id}", a), "40036");
        expect(move(a, other), "200");
        JsonNode roots = expect(get("/categories"), "200");
        assertFalse(roots.valueStream().anyMatch(n -> n.path("id").asLong() == a));
        JsonNode moved = onlyChild(root(roots, other), a);
        assertEquals(90, moved.path("sort").asInt());
        onlyChild(onlyChild(moved, b), c);
        expect(move(a, 0), "200");
        roots = expect(get("/categories"), "200");
        assertTrue(root(roots, other).path("children").isEmpty());
        onlyChild(onlyChild(root(roots, a), b), c);
    }

    @Test
    void rejectsExistingLoopInAncestorsAndAllowsRepairByMovingToRoot() throws Exception {
        long a = newCategory(0), b = newCategory(a), other = newCategory(0);
        jdbcTemplate.update("UPDATE category SET parent_id=? WHERE id=?", b, a);
        expect(move(other, a), "40023");
        expect(post("/categories").content(body(Map.of("name", "新分类", "parentId", b))), "40023");
        expect(move(a, 0), "200");
        onlyChild(root(expect(get("/categories"), "200"), a), b);
    }

    @Test
    void workingCopyProtectsCategoryAndCanBePublishedWithoutChangingIt() throws Exception {
        long id = seedArticle(author, unique("生效稿"), "PUBLISHED");
        long category = newCategory(0);
        JsonNode saved = expect(put("/articles/{id}", id).content(article(0, category)), "200");
        assertTrue(saved.path("hasWorkingCopy").asBoolean());
        expect(delete("/categories/{id}", category), "40037");
        JsonNode editing = expect(get("/articles/{id}/editing", id), "200");
        assertEquals(category, editing.path("categoryId").asLong());
        assertFalse(editing.path("categoryName").asString().isBlank());
        expect(put("/articles/{id}/autosave", id).content(article(1, category)), "200");
        expect(post("/articles/{id}/publish", id).content(article(2, category)), "200");
        expect(delete("/categories/{id}", category), "40037");
        assertEquals(category, expect(get("/articles/{id}", id), "200").path("categoryId").asLong());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void discardOrClearCategoryReleasesReference(boolean discard) throws Exception {
        long id = seedArticle(author, unique("草稿"), "DRAFT");
        long category = newCategory(0);
        expect(put("/articles/{id}/autosave", id).content(article(0, category)), "200");
        expect(delete("/categories/{id}", category), "40037");
        if (discard) {
            expect(delete("/articles/{id}/working-copy", id).param("editRevision", "1"), "200");
        } else {
            expect(put("/articles/{id}/autosave", id).content(article(1, null)), "200");
        }
        expect(delete("/categories/{id}", category), "200");
        expect(put("/articles/{id}/autosave", id).content(article(2, category)), "40031");
    }

    @Test
    void deletedHistoricalCategoryCannotReplaceExistingWork() throws Exception {
        long id = seedArticle(author, unique("历史稿"), "PUBLISHED");
        long category = newCategory(0);
        jdbcTemplate.update("UPDATE article SET category_id=? WHERE id=?", category, id);
        expect(post("/articles/{id}/publish", id).content(article(0, null)), "200");
        expect(delete("/categories/{id}", category), "200");
        expect(put("/articles/{id}", id).content(article(1, null)), "200");
        var before = expect(get("/articles/{id}/editing", id), "200");
        expect(post("/articles/{id}/restore/1", id).param("editRevision", "2"), "40031");
        assertEquals(before, expect(get("/articles/{id}/editing", id), "200"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void trashRestoreOnlyClearsTheMissingCategory(boolean deleteDraftCategory) throws Exception {
        long id = seedArticle(author, unique("回收站"), "PUBLISHED");
        long active = newCategory(0), draft = newCategory(0);
        jdbcTemplate.update("UPDATE article SET category_id=? WHERE id=?", active, id);
        expect(post("/articles/{id}/publish", id).content(article(0, active)), "200");
        expect(put("/articles/{id}", id).content(article(1, draft)), "200");
        expect(delete("/articles/{id}", id), "200");
        expect(delete("/categories/{id}", deleteDraftCategory ? draft : active), "200");
        expect(post("/articles/{id}/restore", id), "200");
        assertEquals(deleteDraftCategory ? active : null,
                jdbcTemplate.queryForObject("SELECT category_id FROM article WHERE id=?", Long.class, id));
        assertEquals(deleteDraftCategory ? null : draft,
                jdbcTemplate.queryForObject("SELECT category_id FROM article_working_copy WHERE article_id=?", Long.class, id));
        assertEquals("正文0", jdbcTemplate.queryForObject("SELECT content FROM article WHERE id=?", String.class, id));
        assertEquals("正文1", expect(get("/articles/{id}/editing", id), "200").path("content").asString());
        assertEquals(active, jdbcTemplate.queryForObject("SELECT category_id FROM article_version WHERE article_id=?", Long.class, id));
    }

    private long newCategory(long parent) throws Exception {
        return expect(post("/categories").content(body(
                Map.of("name", unique("分类"), "parentId", parent, "sort", 10))), "200").asLong();
    }

    private MockHttpServletRequestBuilder move(long id, long parent) {
        return put("/categories/{id}", id).content(body(Map.of("name", "移动分类", "parentId", parent, "sort", 90)));
    }

    private static JsonNode root(JsonNode roots, long id) {
        var matches = roots.valueStream().filter(node -> node.path("id").asLong() == id).toList();
        assertEquals(1, matches.size());
        return matches.getFirst();
    }

    private static JsonNode onlyChild(JsonNode parent, long id) {
        JsonNode children = parent.path("children");
        assertEquals(1, children.size());
        assertEquals(id, children.get(0).path("id").asLong());
        return children.get(0);
    }

    private String article(int revision, Long category) {
        return """
                {"editRevision":%d,"title":"文章","content":"正文%d","editorType":"MARKDOWN","categoryId":%s}
                """.formatted(revision, revision, category);
    }

    private String body(Object request) {
        return objectMapper.writeValueAsString(request);
    }

    private JsonNode expect(MockHttpServletRequestBuilder request, String code) throws Exception {
        var result = mockMvc.perform(request.header(HttpHeaders.AUTHORIZATION, admin).contentType(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.code").value(code)).andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsByteArray()).path("data");
    }
}
