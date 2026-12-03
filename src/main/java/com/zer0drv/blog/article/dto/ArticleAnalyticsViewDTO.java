package com.zer0drv.blog.article.dto;

/** View tally sent by the article reader after opening a public article. */
public record ArticleAnalyticsViewDTO(boolean firstToday, String referrer) {
}
