package com.zer0drv.blog.analytics;

import java.time.LocalDate;
import java.util.List;

public record ContentAnalyticsReport(LocalDate from, LocalDate to, String timezone, Totals totals,
                                     List<Day> trend, List<Article> articles, List<Source> sources,
                                     List<EmptySearch> emptySearches) {
    public record Totals(long views, long uniqueArticleViews) { }

    public record Day(LocalDate date, long views, long uniqueArticleViews) { }

    public record Article(String id, String title, long views, long uniqueArticleViews) { }

    public record Source(String domain, long views) { }

    public record EmptySearch(String term, long count) { }
}
