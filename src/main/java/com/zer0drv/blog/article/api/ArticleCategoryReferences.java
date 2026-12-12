package com.zer0drv.blog.article.api;

/** 分类删除时检查非回收站文章及其持久工作稿，不受文章发布状态限制。 */
public interface ArticleCategoryReferences {
    boolean isReferenced(long categoryId);
}
