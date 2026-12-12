package com.zer0drv.blog.it;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

class ContentUrlIntegrationTests extends IntegrationTestSupport {
    @Test
    void rejectsDisallowedProtocolsForPublicFields() throws Exception {
        String admin = unique("it_url_");
        seedUser(admin, "管理员", "ADMIN");
        String bearer = bearerOf(admin);
        for (var request : java.util.List.of(
                post("/articles").content("""
                        {"title":"文章","content":"正文","editorType":"MARKDOWN","cover":"javascript:void(0)"}
                        """),
                post("/admin/friend-links").content("""
                        {"name":"友链","url":"javascript:void(0)"}
                        """),
                post("/admin/friend-links").content("""
                        {"name":"友链","url":"https://example.org","logo":"data:image/png;base64,"}
                        """),
                put("/users/me").content("""
                        {"nickname":"昵称","avatar":"javascript:void(0)"}
                        """))) {
            mockMvc.perform(request.header(HttpHeaders.AUTHORIZATION, bearer).contentType(MediaType.APPLICATION_JSON))
                    .andExpect(jsonPath("$.code").value("40023"));
        }
    }
}
