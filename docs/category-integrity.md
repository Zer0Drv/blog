# 分类树与文章工作稿引用检查

分类新增和移动时会检查指定父级的完整祖先链。选择自身、后代或已成环的分支返回业务码 `40023`，祖先不存在返回 `40031`。失败时保留原名、排序和父级。将分支移到根层时提交 `parentId=0`。

删除有子分类的分类返回 `40036`。非回收站文章或其持久工作稿仍引用该分类时返回 `40037`，不区分发布状态。先放弃工作稿或移除分类并保存，确认生效稿和其他文章也已解除引用后再删除。

- 历史快照不会阻止删除。恢复版本时如果原分类已删除，返回 `40031` 并保留当前编辑状态，可读取版本详情并手动选择有效分类后重新保存。
- 回收站文章及其工作稿不会阻止删除。恢复到草稿时只清除已失效的分类引用，保留有效分类、正文、工作稿内容和历史快照。
- 管理端改父级按主键顺序锁定有效分类行，再检查祖先链。写入文章或工作稿以及删除分类时都先锁定目标分类行并确认仍有效。删除分类只读取已提交的引用，不反向锁文章行。

## 存量数据检查

本次无需迁移，不自动重写存量分类。可在 MySQL 8.4 上先执行以下只读查询。由根分类向下遍历时不进入循环分支，结果包括环及其下级、父级已缺失的分支。若树深超过 MySQL 的递归深度上限，应先确认数据深度，再在独立会话中调整该上限。

```sql
WITH RECURSIVE reachable AS (
    SELECT id FROM category WHERE deleted=0 AND parent_id=0
    UNION ALL
    SELECT c.id FROM category c JOIN reachable r ON c.parent_id=r.id WHERE c.deleted=0
)
SELECT c.id, c.parent_id, c.name, c.sort
FROM category c LEFT JOIN reachable r ON c.id=r.id
WHERE c.deleted=0 AND r.id IS NULL;
```

核对原有层级，选择需要断开的节点，通过 `PUT /categories/{id}` 保留原名称和排序，显式把父级改为根或有效分支。再次执行查询，并用 `GET /categories` 核对整棵子树。

以下查询列出需要作者确认的存量失效分类，不含回收站和历史版本。

```sql
SELECT a.id, 'article' AS source_table, a.category_id
FROM article a LEFT JOIN category c ON c.id=a.category_id AND c.deleted=0
WHERE a.deleted=0 AND a.category_id IS NOT NULL AND c.id IS NULL
UNION ALL
SELECT a.id, 'article_working_copy', w.category_id
FROM article_working_copy w JOIN article a ON a.id=w.article_id
LEFT JOIN category c ON c.id=w.category_id AND c.deleted=0
WHERE a.deleted=0 AND w.category_id IS NOT NULL AND c.id IS NULL;
```

由作者或管理员在编辑器中选择有效分类或清空分类，再保存。已发布文章需核对工作稿后明确更新发布，避免把未完成的改动带入生效稿。
