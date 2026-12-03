package com.zer0drv.blog.common.analytics;

/** Best-effort capture of public content activity. */
public interface ContentAnalyticsCapture {

    void recordView(Long articleId, boolean firstToday, String referrer, String userAgent);

    void recordEmptySearch(String keyword, String userAgent);
}
