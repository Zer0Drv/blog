CREATE TABLE `content_analytics_view_day` (
    `day` DATE NOT NULL,
    `article_id` BIGINT NOT NULL,
    `source_domain` VARCHAR(253) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `views` BIGINT NOT NULL,
    `unique_article_views` BIGINT NOT NULL,
    PRIMARY KEY (`day`, `article_id`, `source_domain`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE `content_analytics_search_day` (
    `day` DATE NOT NULL,
    `term` VARCHAR(64) COLLATE utf8mb4_bin NOT NULL,
    `hits` BIGINT NOT NULL,
    PRIMARY KEY (`day`, `term`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
