package com.zer0drv.blog.analytics;

import java.time.LocalDate;
import java.time.ZoneOffset;

final class ContentAnalyticsWindow {
    static final int VIEW_DAYS = 90;
    static final int SEARCH_DAYS = 30;

    private ContentAnalyticsWindow() {
    }

    static LocalDate today() {
        return LocalDate.now(ZoneOffset.UTC);
    }

    static LocalDate firstRetainedDay(LocalDate today, int retainedDays) {
        return today.minusDays(retainedDays - 1L);
    }
}
