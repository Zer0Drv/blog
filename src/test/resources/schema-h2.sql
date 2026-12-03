-- 测试库（H2 MySQL 兼容模式）建表脚本。
CREATE TABLE IF NOT EXISTS subscription_publication (
 article_id BIGINT PRIMARY KEY, due_at DATETIME NOT NULL, state VARCHAR(16) DEFAULT 'PENDING',
 lease_until DATETIME NULL, lease_token VARCHAR(32) DEFAULT '', create_time DATETIME DEFAULT CURRENT_TIMESTAMP
);
CREATE TABLE IF NOT EXISTS subscription_delivery (
 article_id BIGINT NOT NULL, user_id BIGINT NOT NULL, state VARCHAR(16) DEFAULT 'PENDING',
 mail_state VARCHAR(16) DEFAULT 'PENDING', attempts INT DEFAULT 0, mail_sent_at DATETIME NULL, create_time DATETIME DEFAULT CURRENT_TIMESTAMP,
 PRIMARY KEY(article_id,user_id)
);
CREATE TABLE IF NOT EXISTS subscription_mail_budget (
 user_id BIGINT PRIMARY KEY, window_started DATETIME NOT NULL, attempts INT DEFAULT 0
);
CREATE TABLE IF NOT EXISTS custom_page (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    slug VARCHAR(200) NOT NULL UNIQUE,
    title VARCHAR(200) NOT NULL,
    content LONGTEXT NOT NULL,
    editor_type VARCHAR(16) NOT NULL DEFAULT 'MARKDOWN',
    status VARCHAR(16) NOT NULL DEFAULT 'DRAFT',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    deleted TINYINT NOT NULL DEFAULT 0
);
-- 不直接跑生产 migration 的原因：H2 约束名 schema 级全局唯一（MySQL 为表级），
-- 生产脚本中 article_like/article_favorite 的 UNIQUE KEY 同名 `uk_article_user` 冲突；
-- 此处约束名统一加表名前缀。ENGINE/CHARSET 表选项在 MySQL 模式下被 H2 忽略，保留以对齐。

-- ========== V1 用户表 ==========
CREATE TABLE IF NOT EXISTS `user`
(
    `id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '用户id',
    `username`    VARCHAR(64)  NOT NULL COMMENT '用户名',
    `password`    VARCHAR(100) NOT NULL DEFAULT '' COMMENT '密码（BCrypt）',
    `email`       VARCHAR(128) NOT NULL DEFAULT '' COMMENT '邮箱',
    `nickname`    VARCHAR(64)  NOT NULL DEFAULT '' COMMENT '昵称',
    `avatar`      VARCHAR(512) NOT NULL DEFAULT '' COMMENT '头像URL',
    `bio`         VARCHAR(255) NOT NULL DEFAULT '' COMMENT '个人简介',
    `role`        VARCHAR(20)  NOT NULL DEFAULT 'USER' COMMENT '角色：ADMIN/AUTHOR/USER',
    `status`      TINYINT      NOT NULL DEFAULT 0 COMMENT '状态：0-正常；1-封禁',
    `github_id`   BIGINT       NULL COMMENT 'GitHub账号id（OAuth绑定）',
    `email_notify_enabled` TINYINT NOT NULL DEFAULT 1 COMMENT '评论邮件通知开关：0-关；1-开',
    article_notify_enabled TINYINT NOT NULL DEFAULT 0,
    article_email_notify_enabled TINYINT NOT NULL DEFAULT 0,
    article_subscribed_at DATETIME NULL,
    article_unsubscribe_token VARCHAR(64) NOT NULL DEFAULT '',
    `create_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`     TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除：0-未删除；1-删除',
    PRIMARY KEY (`id`),
    CONSTRAINT `uk_user_username` UNIQUE (`username`),
    CONSTRAINT `uk_user_email` UNIQUE (`email`),
    KEY `idx_user_github_id` (`github_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '用户表';

-- V2 种子：博主账号 admin / admin123
INSERT INTO `user` (`username`, `password`, `email`, `nickname`, `role`, `status`)
SELECT 'admin', '$2a$10$ubGNSIh9Rg5Nl49HPoOD6ecRzSTnf6TgNBBPaN2uEpPS2eoPB2hXS', 'admin@blog.local', '博主', 'ADMIN', 0
WHERE NOT EXISTS (SELECT 1 FROM `user` WHERE `username` = 'admin');

-- ========== V3 内容模块 ==========
CREATE TABLE IF NOT EXISTS `category`
(
    `id`          BIGINT      NOT NULL AUTO_INCREMENT COMMENT '分类id',
    `name`        VARCHAR(64) NOT NULL COMMENT '分类名',
    `parent_id`   BIGINT      NOT NULL DEFAULT 0 COMMENT '父分类id：0=根分类',
    `sort`        INT         NOT NULL DEFAULT 0 COMMENT '排序值，越小越靠前',
    `create_time` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`     TINYINT     NOT NULL DEFAULT 0 COMMENT '逻辑删除：0-未删除；1-删除',
    PRIMARY KEY (`id`),
    KEY `idx_category_parent_id` (`parent_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '文章分类表';

CREATE TABLE IF NOT EXISTS `tag`
(
    `id`          BIGINT      NOT NULL AUTO_INCREMENT COMMENT '标签id',
    `name`        VARCHAR(64) NOT NULL COMMENT '标签名',
    `create_time` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`     TINYINT     NOT NULL DEFAULT 0 COMMENT '逻辑删除：0-未删除；1-删除',
    PRIMARY KEY (`id`),
    CONSTRAINT `uk_tag_name` UNIQUE (`name`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '文章标签表';

-- article 含 V4（view_count）、V6（is_top / is_recommended）与 V11（slug）追加列
CREATE TABLE IF NOT EXISTS `article`
(
    `id`             BIGINT       NOT NULL AUTO_INCREMENT COMMENT '文章id',
    `title`          VARCHAR(200) NOT NULL COMMENT '标题',
    `slug`           VARCHAR(200) NULL COMMENT '固定链接 slug（唯一；V11）',
    `summary`        VARCHAR(500) NOT NULL DEFAULT '' COMMENT '摘要',
    `content`        LONGTEXT     NOT NULL COMMENT '正文（Markdown 或富文本 HTML）',
    `content_text`   LONGTEXT     NULL COMMENT '正文纯文本（全文搜索用，V7）',
    `editor_type`    VARCHAR(16)  NOT NULL COMMENT '编辑器类型：MARKDOWN/RICHTEXT',
    `cover`          VARCHAR(512) NOT NULL DEFAULT '' COMMENT '封面图URL',
    `category_id`    BIGINT       NULL COMMENT '分类id',
    `author_id`      BIGINT       NOT NULL COMMENT '作者id',
    `status`         VARCHAR(16)  NOT NULL DEFAULT 'DRAFT' COMMENT '状态：DRAFT/PUBLISHED/OFFLINE',
    `edit_revision`  BIGINT NOT NULL DEFAULT 0,
    `visibility`     VARCHAR(16)  NOT NULL DEFAULT 'PUBLIC' COMMENT '可见性：PUBLIC/PASSWORD/PRIVATE（V12）',
    `access_password_hash` VARCHAR(100) NULL COMMENT '口令保护访问口令（BCrypt 哈希，V12）',
    `publish_time`   DATETIME     NULL COMMENT '首次发布时间',
    `view_count`     BIGINT       NOT NULL DEFAULT 0 COMMENT '浏览量',
    `is_top`         TINYINT      NOT NULL DEFAULT 0 COMMENT '置顶：0-否；1-是',
    `is_recommended` TINYINT      NOT NULL DEFAULT 0 COMMENT '推荐位：0-否；1-是',
    `create_time`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`        TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除：0-未删除；1-删除',
    PRIMARY KEY (`id`),
    CONSTRAINT `uk_article_slug` UNIQUE (`slug`),
    KEY `idx_article_status_publish` (`status`, `publish_time`),
    KEY `idx_article_author` (`author_id`),
    KEY `idx_article_category` (`category_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '文章表';

CREATE TABLE IF NOT EXISTS `article_tag`
(
    `id`         BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
    `article_id` BIGINT NOT NULL COMMENT '文章id',
    `tag_id`     BIGINT NOT NULL COMMENT '标签id',
    PRIMARY KEY (`id`),
    CONSTRAINT `uk_article_tag` UNIQUE (`article_id`, `tag_id`),
    KEY `idx_article_tag_tag_id` (`tag_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '文章-标签关联表';

-- ========== V4 互动模块 ==========
CREATE TABLE IF NOT EXISTS `comment`
(
    `id`               BIGINT        NOT NULL AUTO_INCREMENT COMMENT '评论id',
    `article_id`       BIGINT        NOT NULL COMMENT '文章id',
    `user_id`          BIGINT        NOT NULL COMMENT '评论人id',
    `parent_id`        BIGINT        NOT NULL DEFAULT 0 COMMENT '0=主评论；否则为主评论id（严格两层）',
    `reply_to_user_id` BIGINT        NULL COMMENT '被回复人id（回复/@ 场景）',
    `content`          VARCHAR(1000) NOT NULL COMMENT '评论内容',
    `like_count`       INT           NOT NULL DEFAULT 0 COMMENT '点赞数',
    `status`           VARCHAR(16)   NOT NULL DEFAULT 'NORMAL' COMMENT '状态：NORMAL/FOLDED',
    `create_time`      DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`      DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`          TINYINT       NOT NULL DEFAULT 0 COMMENT '逻辑删除：0-未删除；1-删除',
    PRIMARY KEY (`id`),
    KEY `idx_comment_article_parent` (`article_id`, `parent_id`),
    KEY `idx_comment_user` (`user_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '评论表';

CREATE TABLE IF NOT EXISTS `article_like`
(
    `id`          BIGINT   NOT NULL AUTO_INCREMENT COMMENT '主键',
    `article_id`  BIGINT   NOT NULL COMMENT '文章id',
    `user_id`     BIGINT   NOT NULL COMMENT '用户id',
    `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `deleted`     TINYINT  NOT NULL DEFAULT 0 COMMENT '逻辑删除位（保留字段；取消点赞走物理删除）',
    PRIMARY KEY (`id`),
    CONSTRAINT `uk_article_like_article_user` UNIQUE (`article_id`, `user_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '文章点赞关联表';

CREATE TABLE IF NOT EXISTS `article_favorite`
(
    `id`          BIGINT   NOT NULL AUTO_INCREMENT COMMENT '主键',
    `article_id`  BIGINT   NOT NULL COMMENT '文章id',
    `user_id`     BIGINT   NOT NULL COMMENT '用户id',
    `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `deleted`     TINYINT  NOT NULL DEFAULT 0 COMMENT '逻辑删除位（保留字段；取消收藏走物理删除）',
    PRIMARY KEY (`id`),
    CONSTRAINT `uk_article_favorite_article_user` UNIQUE (`article_id`, `user_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '文章收藏关联表';

CREATE TABLE IF NOT EXISTS `comment_like`
(
    `id`          BIGINT   NOT NULL AUTO_INCREMENT COMMENT '主键',
    `comment_id`  BIGINT   NOT NULL COMMENT '评论id',
    `user_id`     BIGINT   NOT NULL COMMENT '用户id',
    `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `deleted`     TINYINT  NOT NULL DEFAULT 0 COMMENT '逻辑删除位（保留字段；取消点赞走物理删除）',
    PRIMARY KEY (`id`),
    CONSTRAINT `uk_comment_like_comment_user` UNIQUE (`comment_id`, `user_id`),
    KEY `idx_comment_like_user` (`user_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '评论点赞关联表';

-- ========== V5 社交模块 ==========
CREATE TABLE IF NOT EXISTS `follow`
(
    `id`          BIGINT   NOT NULL AUTO_INCREMENT COMMENT '主键',
    `follower_id` BIGINT   NOT NULL COMMENT '关注人id',
    `followee_id` BIGINT   NOT NULL COMMENT '被关注人id',
    `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (`id`),
    CONSTRAINT `uk_follow_follower_followee` UNIQUE (`follower_id`, `followee_id`),
    KEY `idx_follow_followee` (`followee_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '关注关系表';

CREATE TABLE IF NOT EXISTS `notification`
(
    `id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `user_id`     BIGINT       NOT NULL COMMENT '接收者id',
    `type`        VARCHAR(32)  NOT NULL COMMENT '类型：COMMENT_REPLY/MENTION/ARTICLE_LIKE/FOLLOW/PRIVATE_MESSAGE/SYSTEM',
    `actor_id`    BIGINT       NULL COMMENT '触发人id（系统通知为空）',
    `article_id`  BIGINT       NULL COMMENT '关联文章id',
    `comment_id`  BIGINT       NULL COMMENT '关联评论id',
    `summary`     VARCHAR(255) NOT NULL DEFAULT '' COMMENT '摘要（如评论片段/文章标题）',
    `read_flag`   TINYINT      NOT NULL DEFAULT 0 COMMENT '已读：0-未读；1-已读',
    `create_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `deleted`     TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除：0-未删除；1-删除',
    PRIMARY KEY (`id`),
    KEY `idx_notification_user_read` (`user_id`, `read_flag`),
    KEY `idx_notification_user_create` (`user_id`, `create_time`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '通知表';

CREATE TABLE IF NOT EXISTS `private_message`
(
    `id`          BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `sender_id`   BIGINT        NOT NULL COMMENT '发送人id',
    `receiver_id` BIGINT        NOT NULL COMMENT '接收人id',
    `content`     VARCHAR(1000) NOT NULL COMMENT '消息内容',
    `read_flag`   TINYINT       NOT NULL DEFAULT 0 COMMENT '已读：0-未读；1-已读',
    `create_time` DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `deleted`     TINYINT       NOT NULL DEFAULT 0 COMMENT '逻辑删除：0-未删除；1-删除',
    PRIMARY KEY (`id`),
    KEY `idx_message_sender_receiver` (`sender_id`, `receiver_id`),
    KEY `idx_message_receiver_read` (`receiver_id`, `read_flag`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '私信表';

-- ========== V6 管理后台 ==========
CREATE TABLE IF NOT EXISTS `sensitive_word`
(
    `id`          BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键',
    `word`        VARCHAR(64) NOT NULL COMMENT '敏感词',
    `create_time` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`     TINYINT     NOT NULL DEFAULT 0 COMMENT '逻辑删除：0-未删除；1-删除',
    PRIMARY KEY (`id`),
    CONSTRAINT `uk_sensitive_word_word` UNIQUE (`word`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '敏感词表';

-- ========== V7 P0 article 系 ==========
-- 文章版本快照表；content_text 列已并入上方 article CREATE TABLE。
-- H2 不支持 FULLTEXT ngram 索引，测试库不建 ft_article_search（搜索走 LIKE 兜底路径）。
CREATE TABLE IF NOT EXISTS `article_version`
(
    `id`          BIGINT       NOT NULL AUTO_INCREMENT,
    `article_id`  BIGINT       NOT NULL COMMENT '文章id',
    `version`     INT          NOT NULL COMMENT '版本号（自 1 递增）',
    `title`       VARCHAR(200) NOT NULL,
    `summary`     VARCHAR(500) NOT NULL DEFAULT '',
    `content`     LONGTEXT     NOT NULL,
    `editor_type` VARCHAR(16)  NOT NULL,
    `cover`       VARCHAR(512) NOT NULL DEFAULT '',
    `category_id` BIGINT       NULL,
    `create_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '快照时间',
    `deleted`     TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除：0-未删除；1-删除',
    PRIMARY KEY (`id`),
    CONSTRAINT `uk_article_version_article_version` UNIQUE (`article_id`, `version`),
    KEY `idx_article_version_article` (`article_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '文章版本快照表';

-- ========== V9 P0 infra 系（站点配置 + 附件库） ==========
CREATE TABLE IF NOT EXISTS `site_config`
(
    `id`           BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
    `config_key`   VARCHAR(64)   NOT NULL COMMENT '配置键',
    `config_value` VARCHAR(1024) NOT NULL DEFAULT '' COMMENT '配置值',
    `description`  VARCHAR(255)  NOT NULL DEFAULT '' COMMENT '说明',
    `update_time`  DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`      TINYINT       NOT NULL DEFAULT 0 COMMENT '逻辑删除：0-未删除；1-删除',
    PRIMARY KEY (`id`),
    CONSTRAINT `uk_site_config_key` UNIQUE (`config_key`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '站点配置表';

-- 种子：7 个已知配置键（幂等，与 V9 迁移一致）
INSERT INTO `site_config` (`config_key`, `config_value`, `description`)
SELECT 'site.name', 'Blog', '站点名称'
WHERE NOT EXISTS (SELECT 1 FROM `site_config` WHERE `config_key` = 'site.name');
INSERT INTO `site_config` (`config_key`, `config_value`, `description`)
SELECT 'site.description', '记录与分享', '站点描述'
WHERE NOT EXISTS (SELECT 1 FROM `site_config` WHERE `config_key` = 'site.description');
INSERT INTO `site_config` (`config_key`, `config_value`, `description`)
SELECT 'site.logo', '', '站点 Logo URL'
WHERE NOT EXISTS (SELECT 1 FROM `site_config` WHERE `config_key` = 'site.logo');
INSERT INTO `site_config` (`config_key`, `config_value`, `description`)
SELECT 'site.icp', '', 'ICP 备案号'
WHERE NOT EXISTS (SELECT 1 FROM `site_config` WHERE `config_key` = 'site.icp');
INSERT INTO `site_config` (`config_key`, `config_value`, `description`)
SELECT 'site.footer', '', '页脚自定义内容'
WHERE NOT EXISTS (SELECT 1 FROM `site_config` WHERE `config_key` = 'site.footer');
INSERT INTO `site_config` (`config_key`, `config_value`, `description`)
SELECT 'site.base_url', 'http://localhost:5173', '前端站点对外地址（RSS/邮件链接拼接用，不对外公开）'
WHERE NOT EXISTS (SELECT 1 FROM `site_config` WHERE `config_key` = 'site.base_url');
INSERT INTO `site_config` (`config_key`, `config_value`, `description`)
SELECT 'comment.review_required', 'false', '评论审核开关：true-发表评论先进入待审核队列'
WHERE NOT EXISTS (SELECT 1 FROM `site_config` WHERE `config_key` = 'comment.review_required');
INSERT INTO site_config (config_key, config_value, description)
SELECT 'site.page_navigation', '[]', '自定义页面导航'
WHERE NOT EXISTS (SELECT 1 FROM site_config WHERE config_key = 'site.page_navigation');

CREATE TABLE IF NOT EXISTS `attachment_group`
(
    `id`          BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键',
    `user_id`     BIGINT      NOT NULL COMMENT '属主用户id',
    `name`        VARCHAR(64) NOT NULL COMMENT '分组名',
    `sort`        INT         NOT NULL DEFAULT 0 COMMENT '排序值，越小越靠前',
    `create_time` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`     TINYINT     NOT NULL DEFAULT 0 COMMENT '逻辑删除：0-未删除；1-删除',
    PRIMARY KEY (`id`),
    KEY `idx_attachment_group_user` (`user_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '附件分组表';

CREATE TABLE IF NOT EXISTS `attachment`
(
    `id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `user_id`     BIGINT       NOT NULL COMMENT '上传者id',
    `group_id`    BIGINT       NULL COMMENT '分组id（NULL=未分组）',
    `url`         VARCHAR(512) NOT NULL COMMENT '访问URL',
    `object_key`  VARCHAR(255) NOT NULL DEFAULT '' COMMENT '存储对象名（yyyyMM/uuid.ext）',
    `storage`     VARCHAR(16)  NOT NULL DEFAULT 'LOCAL' COMMENT '存储：MINIO/LOCAL',
    `filename`    VARCHAR(255) NOT NULL DEFAULT '' COMMENT '原始文件名',
    `media_type`  VARCHAR(64)  NOT NULL DEFAULT '',
    `size_bytes`  BIGINT       NOT NULL DEFAULT 0,
    `create_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `deleted`     TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除：0-未删除；1-删除',
    PRIMARY KEY (`id`),
    KEY `idx_attachment_user` (`user_id`),
    KEY `idx_attachment_group` (`group_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '附件表';
CREATE TABLE IF NOT EXISTS sys_config (
    config_key VARCHAR(128) NOT NULL PRIMARY KEY,
    config_value TEXT NULL,
    value_type VARCHAR(16) NOT NULL,
    group_name VARCHAR(32) NOT NULL,
    description VARCHAR(512) NOT NULL,
    validation_rule TEXT NOT NULL,
    hot_reload BOOLEAN NOT NULL,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS sys_config_audit (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    config_key VARCHAR(128) NOT NULL,
    action VARCHAR(16) NOT NULL,
    old_value TEXT NOT NULL,
    new_value TEXT NOT NULL,
    old_source VARCHAR(16) NOT NULL,
    new_source VARCHAR(16) NOT NULL,
    operator_id BIGINT NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    KEY idx_sys_config_audit_time (create_time, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS attachment_cleanup_lock (
    id INT NOT NULL PRIMARY KEY
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
INSERT INTO attachment_cleanup_lock(id) SELECT 1 WHERE NOT EXISTS (SELECT 1 FROM attachment_cleanup_lock WHERE id=1);

CREATE TABLE IF NOT EXISTS attachment_cleanup (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    storage VARCHAR(16) NOT NULL,
    object_key VARCHAR(255) NOT NULL,
    size_bytes BIGINT NOT NULL,
    fingerprint VARCHAR(255) NOT NULL,
    state VARCHAR(16) NOT NULL DEFAULT 'OBSERVING',
    marked_at DATETIME NOT NULL,
    eligible_at DATETIME NOT NULL,
    completed_at DATETIME NULL,
    reclaimed_bytes BIGINT NOT NULL DEFAULT 0,
    operator_id BIGINT NOT NULL,
    last_error VARCHAR(255) NOT NULL DEFAULT '',
    UNIQUE KEY uk_attachment_cleanup_object(storage, object_key),
    KEY idx_attachment_cleanup_state(state, eligible_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- P1：友情链接（issue #17）
-- 对标 WordPress Links / Halo 友链插件：名称/URL/Logo/描述/排序/启停状态
CREATE TABLE IF NOT EXISTS `friend_link` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `name` VARCHAR(64) NOT NULL COMMENT '站点名称',
  `url` VARCHAR(512) NOT NULL COMMENT '链接地址',
  `logo` VARCHAR(512) NOT NULL DEFAULT '' COMMENT 'Logo 图片 URL',
  `description` VARCHAR(255) NOT NULL DEFAULT '' COMMENT '一句话描述',
  `sort` INT NOT NULL DEFAULT 0 COMMENT '排序值（升序，越小越靠前）',
  `status` TINYINT NOT NULL DEFAULT 1 COMMENT '状态：1-启用 0-停用',
  `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `deleted` TINYINT NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`),
  KEY `idx_friend_link_status_sort` (`status`, `sort`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='友情链接表';
CREATE TABLE IF NOT EXISTS user_totp (
    user_id BIGINT NOT NULL PRIMARY KEY,
    secret VARCHAR(256) NULL,
    enabled BOOLEAN NOT NULL DEFAULT FALSE,
    setup_expires BIGINT NOT NULL DEFAULT 0,
    last_step BIGINT NOT NULL DEFAULT -1,
    failures INT NOT NULL DEFAULT 0,
    blocked_until BIGINT NOT NULL DEFAULT 0
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS totp_recovery (
    user_id BIGINT NOT NULL,
    code_hash CHAR(64) NOT NULL,
    PRIMARY KEY (user_id, code_hash)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- One outstanding challenge per user; random bearer is stored only as SHA-256.
CREATE TABLE IF NOT EXISTS totp_challenge (
    user_id BIGINT NOT NULL PRIMARY KEY,
    token_hash CHAR(64) NOT NULL UNIQUE,
    credential_hash CHAR(64) NOT NULL,
    expires_at BIGINT NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS comment_notification_removal (
    comment_id BIGINT PRIMARY KEY,
    reason VARCHAR(32) NOT NULL,
    removed_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE TABLE IF NOT EXISTS notification_retraction_audit (
    notification_id BIGINT PRIMARY KEY,
    operator_id BIGINT NOT NULL,
    retracted_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
-- Content snapshots cannot track subsequent deletion/visibility changes. Remove historical copies.
UPDATE notification SET summary='' WHERE comment_id IS NOT NULL;

ALTER TABLE `user` ADD COLUMN IF NOT EXISTS session_version BIGINT NOT NULL DEFAULT 0;
CREATE TABLE IF NOT EXISTS auth_refresh_session (
    token_hash VARCHAR(64) PRIMARY KEY,
    user_id BIGINT NOT NULL,
    session_version BIGINT NOT NULL,
    family VARCHAR(64) NOT NULL,
    access_jti VARCHAR(64) NOT NULL,
    expires_at BIGINT NOT NULL,
    consumed BOOLEAN NOT NULL DEFAULT FALSE,
    revoked BOOLEAN NOT NULL DEFAULT FALSE,
    device_label VARCHAR(64),
    last_active_at BIGINT,
    INDEX idx_refresh_user(user_id),
    INDEX idx_refresh_user_family(user_id, family),
    INDEX idx_refresh_access_jti(access_jti)
);

CREATE TABLE IF NOT EXISTS owner_operation_lock (id INT PRIMARY KEY);
INSERT INTO owner_operation_lock(id) SELECT 1 WHERE NOT EXISTS (SELECT 1 FROM owner_operation_lock WHERE id=1);
CREATE TABLE IF NOT EXISTS owner_operation_audit (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    operator_id BIGINT NOT NULL,
    target_id BIGINT NOT NULL,
    action VARCHAR(32) NOT NULL,
    outcome VARCHAR(16) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- V21: ordered author-owned article series, physically deleted as a collection.
CREATE TABLE IF NOT EXISTS article_working_copy (
  article_id BIGINT NOT NULL PRIMARY KEY,
  title VARCHAR(200) NOT NULL DEFAULT '',
  slug VARCHAR(200) NOT NULL,
  summary VARCHAR(500) NOT NULL DEFAULT '',
  content LONGTEXT NOT NULL,
  editor_type VARCHAR(16) NOT NULL,
  cover VARCHAR(512) NOT NULL DEFAULT '',
  category_id BIGINT NULL,
  tag_ids LONGTEXT NOT NULL,
  visibility VARCHAR(16) NOT NULL,
  access_password_hash VARCHAR(100) NULL,
  publish_time DATETIME NULL,
  update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS article_series (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    owner_id BIGINT NOT NULL,
    title VARCHAR(200) NOT NULL,
    description VARCHAR(2000) NOT NULL DEFAULT '',
    cover VARCHAR(512) NOT NULL DEFAULT '',
    slug VARCHAR(200) NOT NULL UNIQUE,
    status VARCHAR(16) NOT NULL DEFAULT 'DRAFT',
    revision BIGINT NOT NULL DEFAULT 0,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX idx_article_series_owner(owner_id,update_time,id),
    INDEX idx_article_series_status(status,update_time,id)
);
CREATE TABLE IF NOT EXISTS article_series_item (
    series_id BIGINT NOT NULL,
    article_id BIGINT NOT NULL,
    position INT NOT NULL,
    PRIMARY KEY(series_id,article_id),
    UNIQUE(series_id,position),
    INDEX idx_series_item_article(article_id)
);

CREATE TABLE IF NOT EXISTS content_analytics_view_day (
    `day` DATE NOT NULL,
    article_id BIGINT NOT NULL,
    source_domain VARCHAR(253) NOT NULL,
    views BIGINT NOT NULL,
    unique_article_views BIGINT NOT NULL,
    PRIMARY KEY (`day`, article_id, source_domain)
);

CREATE TABLE IF NOT EXISTS content_analytics_search_day (
    `day` DATE NOT NULL,
    term VARCHAR(64) NOT NULL,
    hits BIGINT NOT NULL,
    PRIMARY KEY (`day`, term)
);
