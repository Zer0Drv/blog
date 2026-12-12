package com.zer0drv.blog.it;

import com.zer0drv.blog.site.service.SiteConfigService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.ResultActions;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.xpath;

@TestPropertySource(properties =
        "spring.datasource.url=jdbc:h2:mem:blog_atom;MODE=MySQL;NON_KEYWORDS=USER;DB_CLOSE_DELAY=-1")
class AtomFeedIntegrationTests extends IntegrationTestSupport {
    private static final Map<String, String> NS = Map.of("a", "http://www.w3.org/2005/Atom");

    @Autowired private SiteConfigService site;

    private ResultActions feed(String expectedTime) throws Exception {
        return mockMvc.perform(get("/atom.xml"))
                .andExpect(status().isOk())
                .andExpect(xpath("/a:feed/a:id", NS).nodeCount(1))
                .andExpect(xpath("/a:feed/a:id", NS).string("https://example.org/blog/atom.xml"))
                .andExpect(xpath("/a:feed/a:updated", NS).nodeCount(1))
                .andExpect(xpath("/a:feed/a:updated", NS).string(expectedTime));
    }

    private static String utc(LocalDateTime time) {
        return time.atZone(ZoneId.systemDefault()).toInstant().toString();
    }

    @Test
    void metadataTracksOnlyPublishedContentAndFeedSettings() throws Exception {
        LocalDateTime configured = LocalDateTime.of(2020, 1, 1, 0, 0);
        LocalDateTime published = configured.plusDays(1);
        LocalDateTime modified = configured.plusDays(2);
        site.setAll(Map.of("site.base_url", ""));
        mockMvc.perform(get("/atom.xml")).andExpect(status().isOk())
                .andExpect(xpath("/a:feed/a:id", NS).string("http://localhost:5173/atom.xml"));
        jdbcTemplate.update("UPDATE site_config SET config_value=? WHERE config_key='site.base_url'",
                "https://example.org/blog/");
        jdbcTemplate.update("UPDATE site_config SET update_time=?", configured);
        // 刷新同一份缓存，无关配置的修改时间不能进入订阅源。
        site.setAll(Map.of("site.icp", "备案号"));
        feed(utc(configured)).andExpect(xpath("/a:feed/a:entry", NS).nodeCount(0));

        long author = seedUser(unique("atom_"), "订阅作者", "AUTHOR");
        long id = seedArticle(author, unique("首发"), "PUBLISHED");
        jdbcTemplate.update("UPDATE article SET publish_time=?, update_time=? WHERE id=?", published, configured, id);
        feed(utc(published)).andExpect(xpath("/a:feed/a:entry/a:updated", NS).string(utc(published)));

        jdbcTemplate.update("UPDATE article SET title=?, update_time=? WHERE id=?", "修订", modified, id);
        feed(utc(modified)).andExpect(xpath("/a:feed/a:entry/a:title", NS).string("修订"))
                .andExpect(xpath("/a:feed/a:entry/a:published", NS).string(utc(published)))
                .andExpect(xpath("/a:feed/a:entry/a:updated", NS).string(utc(modified)));

        mockMvc.perform(get("/articles/{id}", id)).andExpect(status().isOk());
        feed(utc(modified));
        site.setAll(Map.of("site.name", "新站名"));
        assertTrue(site.feedMetadata().updatedAt().isAfter(modified.atZone(ZoneId.systemDefault()).toInstant()));
        feed(site.feedMetadata().updatedAt().toString()).andExpect(xpath("/a:feed/a:title", NS).string("新站名"));
    }
}
