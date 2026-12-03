package com.zer0drv.blog.analytics;

import com.zer0drv.blog.article.api.PublicArticleVisibility;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.regex.Pattern;

/** Writes aggregate-only rows. Callers supply a sanitized term or domain, never a request or visitor ID. */
@Service
@RequiredArgsConstructor
public class ContentAnalyticsWriter {
    private static final Pattern SOURCE_DOMAIN = Pattern.compile("[a-z0-9][a-z0-9.-]{0,252}");
    private static final int MAX_TERM_LENGTH = 64;
    private static final String RECORD_VIEW = """
            INSERT INTO content_analytics_view_day (`day`, article_id, source_domain, views, unique_article_views)
            SELECT ?, id, ?, 1, ? FROM article WHERE id = ? AND
            """ + PublicArticleVisibility.SQL + """

            ON DUPLICATE KEY UPDATE views = views + 1, unique_article_views = unique_article_views + ?
            """;

    private final JdbcTemplate jdbc;

    public void recordView(LocalDate day, Long articleId, boolean firstToday, String source) {
        if (!inRetention(day, ContentAnalyticsWindow.VIEW_DAYS)
                || articleId == null || (source != null && !SOURCE_DOMAIN.matcher(source).matches())) {
            return;
        }
        int unique = firstToday ? 1 : 0;
        jdbc.update(RECORD_VIEW, day, source == null ? "" : source, unique, articleId, unique);
    }

    public void recordEmptySearch(LocalDate day, String term) {
        if (!inRetention(day, ContentAnalyticsWindow.SEARCH_DAYS)
                || term == null || term.isBlank() || term.codePointCount(0, term.length()) > MAX_TERM_LENGTH) {
            return;
        }
        jdbc.update("""
                INSERT INTO content_analytics_search_day (`day`, term, hits) VALUES (?, ?, 1)
                ON DUPLICATE KEY UPDATE hits = hits + 1
                """, day, term);
    }

    @Scheduled(cron = "0 15 0 * * *", zone = "UTC")
    public void purgeExpired() {
        purgeExpired(ContentAnalyticsWindow.today());
    }

    void purgeExpired(LocalDate today) {
        jdbc.update("DELETE FROM content_analytics_view_day WHERE `day` < ?",
                ContentAnalyticsWindow.firstRetainedDay(today, ContentAnalyticsWindow.VIEW_DAYS));
        jdbc.update("DELETE FROM content_analytics_search_day WHERE `day` < ?",
                ContentAnalyticsWindow.firstRetainedDay(today, ContentAnalyticsWindow.SEARCH_DAYS));
    }

    private static boolean inRetention(LocalDate day, int retainedDays) {
        LocalDate today = ContentAnalyticsWindow.today();
        return day != null && !day.isAfter(today)
                && !day.isBefore(ContentAnalyticsWindow.firstRetainedDay(today, retainedDays));
    }
}
