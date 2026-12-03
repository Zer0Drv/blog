package com.zer0drv.blog.analytics;

import com.zer0drv.blog.analytics.ContentAnalyticsReport.Article;
import com.zer0drv.blog.analytics.ContentAnalyticsReport.Day;
import com.zer0drv.blog.analytics.ContentAnalyticsReport.EmptySearch;
import com.zer0drv.blog.analytics.ContentAnalyticsReport.Source;
import com.zer0drv.blog.analytics.ContentAnalyticsReport.Totals;
import com.zer0drv.blog.article.api.PublicArticleVisibility;
import com.zer0drv.blog.common.exception.BusinessException;
import com.zer0drv.blog.common.response.StatusCode;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class ContentAnalyticsReportService {
    private static final int TOP_LIMIT = 20;
    private static final int MINIMUM_SEARCH_COUNT = 3;
    private static final String METRICS = "SUM(v.views) AS views, SUM(v.unique_article_views) AS unique_article_views";
    private static final String PUBLIC_VIEWS = """
            FROM content_analytics_view_day v
            JOIN article a ON a.id = v.article_id
            WHERE v.`day` BETWEEN ? AND ? AND
            """ + PublicArticleVisibility.SQL + "\n";

    private final JdbcTemplate jdbc;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ContentAnalyticsReport report(LocalDate from, LocalDate to) {
        LocalDate today = ContentAnalyticsWindow.today();
        if (from == null || to == null || to.isBefore(from) || to.isAfter(today)
                || ChronoUnit.DAYS.between(from, to) >= ContentAnalyticsWindow.VIEW_DAYS) {
            throw new BusinessException(StatusCode.PARAM_INVALID.getCode(), "日期范围须按 UTC 选择，最多 90 天且不能晚于今天");
        }

        LocalDate firstViewDay = firstReportDay(from, today, ContentAnalyticsWindow.VIEW_DAYS);
        Map<LocalDate, Day> days = new HashMap<>();
        List<Article> articles = List.of();
        List<Source> sources = List.of();
        if (!firstViewDay.isAfter(to)) {
            for (Day day : recordedDays(firstViewDay, to)) {
                days.put(day.date(), day);
            }
            articles = topArticles(firstViewDay, to);
            sources = topSources(firstViewDay, to);
        }

        List<Day> trend = from.datesUntil(to.plusDays(1))
                .map(date -> days.getOrDefault(date, new Day(date, 0, 0))).toList();
        Totals totals = new Totals(trend.stream().mapToLong(Day::views).sum(),
                trend.stream().mapToLong(Day::uniqueArticleViews).sum());
        LocalDate firstSearchDay = firstReportDay(from, today, ContentAnalyticsWindow.SEARCH_DAYS);
        List<EmptySearch> searches = firstSearchDay.isAfter(to) ? List.of() : topSearches(firstSearchDay, to);
        return new ContentAnalyticsReport(from, to, "UTC", totals, trend, articles, sources, searches);
    }

    private List<Day> recordedDays(LocalDate from, LocalDate to) {
        return jdbc.query("SELECT v.`day`, " + METRICS + "\n" + PUBLIC_VIEWS + "GROUP BY v.`day`",
                (rs, row) -> new Day(rs.getObject("day", LocalDate.class), rs.getLong("views"),
                        rs.getLong("unique_article_views")), from, to);
    }

    private List<Article> topArticles(LocalDate from, LocalDate to) {
        return jdbc.query("SELECT a.id, a.title, " + METRICS + "\n" + PUBLIC_VIEWS + """
                GROUP BY a.id, a.title ORDER BY views DESC, a.id LIMIT ?
                """, (rs, row) -> new Article(rs.getString("id"), rs.getString("title"), rs.getLong("views"),
                        rs.getLong("unique_article_views")), from, to, TOP_LIMIT);
    }

    private List<Source> topSources(LocalDate from, LocalDate to) {
        return jdbc.query("SELECT NULLIF(v.source_domain, '') AS domain, SUM(v.views) AS views\n" + PUBLIC_VIEWS + """
                GROUP BY v.source_domain ORDER BY views DESC, v.source_domain LIMIT ?
                """, (rs, row) -> new Source(rs.getString("domain"), rs.getLong("views")), from, to, TOP_LIMIT);
    }

    private List<EmptySearch> topSearches(LocalDate from, LocalDate to) {
        return jdbc.query("""
                SELECT term, SUM(hits) AS hits FROM content_analytics_search_day
                WHERE `day` BETWEEN ? AND ? GROUP BY term HAVING SUM(hits) >= ?
                ORDER BY hits DESC, term LIMIT ?
                """, (rs, row) -> new EmptySearch(rs.getString("term"), rs.getLong("hits")),
                from, to, MINIMUM_SEARCH_COUNT, TOP_LIMIT);
    }

    private static LocalDate firstReportDay(LocalDate from, LocalDate today, int retainedDays) {
        LocalDate firstRetainedDay = ContentAnalyticsWindow.firstRetainedDay(today, retainedDays);
        return from.isBefore(firstRetainedDay) ? firstRetainedDay : from;
    }
}
