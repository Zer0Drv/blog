package com.zer0drv.blog.article.api;

/** Shared predicate for native SQL queries over an unaliased article row. */
public final class PublicArticleVisibility {

    public static final String SQL =
            "status = 'PUBLISHED' AND publish_time IS NOT NULL AND publish_time <= NOW() AND deleted = 0"
                    + " AND visibility = 'PUBLIC'";

    private PublicArticleVisibility() {
    }
}
