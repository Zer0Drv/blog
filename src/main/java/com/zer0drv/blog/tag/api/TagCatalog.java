package com.zer0drv.blog.tag.api;

import java.util.List;

/** 文章导入导出需要的标签操作。 */
public interface TagCatalog {

    /** 返回有效标签的 ID，同名标签已删除时恢复，缺失时创建。 */
    long resolveForImport(String name);

    List<String> namesByIds(List<Long> ids);
}
