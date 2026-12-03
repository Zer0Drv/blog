package com.zer0drv.blog.analytics;

import com.zer0drv.blog.analytics.ContentAnalyticsReport.Article;
import com.zer0drv.blog.analytics.ContentAnalyticsReport.Day;
import com.zer0drv.blog.analytics.ContentAnalyticsReport.EmptySearch;
import com.zer0drv.blog.analytics.ContentAnalyticsReport.Source;
import com.zer0drv.blog.analytics.ContentAnalyticsReport.Totals;
import com.zer0drv.blog.common.exception.BusinessException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ContentAnalyticsPersistenceTest {
    private EmbeddedDatabase database;
    private JdbcTemplate jdbc;
    private ContentAnalyticsWriter writer;
    private ContentAnalyticsReportService reports;
    private LocalDate today;

    @BeforeEach
    void setUp() {
        database = new EmbeddedDatabaseBuilder()
                .setType(EmbeddedDatabaseType.H2)
                .setName("content_analytics_" + UUID.randomUUID() + ";MODE=MySQL")
                .addScript("classpath:db/migration/V25__content_analytics.sql")
                .build();
        jdbc = new JdbcTemplate(database);
        jdbc.execute("""
                CREATE TABLE article (
                    id BIGINT PRIMARY KEY,
                    title VARCHAR(200) NOT NULL,
                    status VARCHAR(16) NOT NULL,
                    publish_time TIMESTAMP,
                    deleted INT NOT NULL,
                    visibility VARCHAR(16) NOT NULL
                )
                """);
        writer = new ContentAnalyticsWriter(jdbc);
        reports = new ContentAnalyticsReportService(jdbc);
        today = ContentAnalyticsWindow.today();
    }

    @AfterEach
    void closeDatabase() {
        if (database != null) {
            database.shutdown();
        }
    }

    @Test
    void aggregatesRepeatedViewsAcrossSourcesAndFillsMissingDays() {
        long id = 9007199254740993L;
        saveArticle(id, "PUBLIC");
        LocalDate yesterday = today.minusDays(1);
        writer.recordView(yesterday, id, true, null);
        writer.recordView(yesterday, id, false, null);
        writer.recordView(yesterday, id, false, "news.example");
        writer.recordView(today, id, true, "news.example");
        writer.recordView(today, id, false, "news.example/path?secret=value");

        ContentAnalyticsReport report = reports.report(today.minusDays(2), today);

        assertThat(report.timezone()).isEqualTo("UTC");
        assertThat(report.totals()).isEqualTo(new Totals(4, 2));
        assertThat(report.trend()).containsExactly(new Day(today.minusDays(2), 0, 0),
                new Day(yesterday, 3, 1), new Day(today, 1, 1));
        assertThat(report.articles()).containsExactly(new Article(Long.toString(id), "Article " + id, 4, 2));
        assertThat(report.sources()).containsExactly(new Source(null, 2), new Source("news.example", 2));
    }

    @Test
    void hiddenOrRemovedArticlesAreExcludedAtWriteAndRead() {
        saveArticle(1, "PASSWORD");
        saveArticle(2, "PRIVATE");
        saveArticle(3, "PUBLIC");
        saveArticle(4, "PUBLIC");
        saveArticle(5, "PUBLIC");
        saveArticle(6, "PUBLIC");
        jdbc.update("UPDATE article SET publish_time=? WHERE id=3", LocalDateTime.now().plusDays(1));
        for (long id = 1; id <= 7; id++) {
            writer.recordView(today, id, true, "example.com");
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM content_analytics_view_day", Long.class)).isEqualTo(3);

        jdbc.update("UPDATE article SET status='OFFLINE' WHERE id=4");
        jdbc.update("UPDATE article SET deleted=1 WHERE id=5");
        jdbc.update("UPDATE article SET visibility='PRIVATE' WHERE id=6");
        ContentAnalyticsReport report = reports.report(today, today);

        assertThat(report.totals()).isEqualTo(new Totals(0, 0));
        assertThat(report.trend()).containsExactly(new Day(today, 0, 0));
        assertThat(report.articles()).isEmpty();
        assertThat(report.sources()).isEmpty();
    }

    @Test
    void onlyRepeatedTermsWithinSelectedRetentionWindowAreReported() {
        writer.recordEmptySearch(today.minusDays(1), "java");
        writer.recordEmptySearch(today, "java");
        writer.recordEmptySearch(today, "java");
        writer.recordEmptySearch(today, "rare term");
        writer.recordEmptySearch(today.minusDays(31), "java");
        writer.recordEmptySearch(today, "a".repeat(65));

        assertThat(reports.report(today, today).emptySearches()).isEmpty();
        assertThat(reports.report(today.minusDays(29), today).emptySearches())
                .containsExactly(new EmptySearch("java", 3));
        assertThat(jdbc.queryForObject("SELECT SUM(hits) FROM content_analytics_search_day", Long.class)).isEqualTo(4);
    }

    @Test
    void retentionRemovesExpiredBucketsAndPreservesInclusiveBoundaries() {
        saveArticle(1, "PUBLIC");
        LocalDate oldestView = today.minusDays(89);
        LocalDate oldestSearch = today.minusDays(29);
        LocalDate expiredView = oldestView.minusDays(1);
        LocalDate expiredSearch = oldestSearch.minusDays(1);
        writer.recordView(oldestView, 1L, true, null);
        writer.recordEmptySearch(oldestSearch, "keep");
        jdbc.update("INSERT INTO content_analytics_view_day VALUES (?, 1, '', 10, 7)", expiredView);
        jdbc.update("INSERT INTO content_analytics_search_day VALUES (?, 'old', 10)", expiredSearch);
        writer.recordView(expiredView, 1L, false, null);
        writer.recordEmptySearch(expiredSearch, "old");

        ContentAnalyticsReport viewBeforePurge = reports.report(expiredView, oldestView);
        assertThat(viewBeforePurge.trend()).containsExactly(new Day(expiredView, 0, 0), new Day(oldestView, 1, 1));
        assertThat(reports.report(expiredSearch, oldestSearch).emptySearches()).isEmpty();
        assertThat(jdbc.queryForObject("SELECT SUM(hits) FROM content_analytics_search_day", Long.class)).isEqualTo(11);

        writer.purgeExpired(today);
        writer.purgeExpired(today);

        assertThat(jdbc.queryForList("SELECT `day` FROM content_analytics_view_day", LocalDate.class))
                .containsExactly(oldestView);
        assertThat(jdbc.queryForList("SELECT `day` FROM content_analytics_search_day", LocalDate.class))
                .containsExactly(oldestSearch);
    }

    @Test
    void reportRangeSupportsExactlyNinetyDaysAndRejectsInvalidRanges() {
        assertThat(reports.report(today.minusDays(89), today).trend()).hasSize(90);
        assertThatThrownBy(() -> reports.report(today.minusDays(90), today)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> reports.report(today, today.minusDays(1))).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> reports.report(today, today.plusDays(1))).isInstanceOf(BusinessException.class);
    }

    private void saveArticle(long id, String visibility) {
        jdbc.update("INSERT INTO article VALUES (?, ?, 'PUBLISHED', ?, 0, ?)",
                id, "Article " + id, LocalDateTime.now().minusDays(1), visibility);
    }
}
