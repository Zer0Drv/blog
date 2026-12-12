# 评论点赞数核对与修复（#153）

`comment_like` 每条记录代表一个有效点赞，取消时物理删除，`deleted` 是保留字段。
旧版可能在评论移入回收站后删除点赞记录，却没有扣减 `comment.like_count`。
新版同步更新回收站中的计数，恢复主评论或回复时按实际关联数校准。
升级不执行数据迁移，已在旧版恢复的评论可按下文核对。

## 只读核对

在目标库执行以下查询。它覆盖主评论和回复，包括回收站内的评论以及实际零赞的评论。
结果为空表示计数一致，无需修复。

```sql
SELECT c.id, c.parent_id, c.deleted, c.like_count AS stored_count,
       COALESCE(l.actual_count, 0) AS actual_count
FROM `comment` c
LEFT JOIN (
    SELECT comment_id, COUNT(*) AS actual_count FROM comment_like GROUP BY comment_id
) l ON l.comment_id = c.id
WHERE c.like_count <> COALESCE(l.actual_count, 0)
ORDER BY c.id;
```

## 维护窗口内修复

确认所有写入实例均已升级。若发现偏差，先备份并确认可恢复，暂停评论、互动与相关级联删除等写入，
等在途事务结束后再次核对并保存差异清单。以下 MySQL 语句仅更新计数不一致的评论，保留原更新时间。

```sql
START TRANSACTION;

UPDATE `comment` c
LEFT JOIN (
    SELECT comment_id, COUNT(*) AS actual_count FROM comment_like GROUP BY comment_id
) l ON l.comment_id = c.id
SET c.like_count = COALESCE(l.actual_count, 0), c.update_time = c.update_time
WHERE c.like_count <> COALESCE(l.actual_count, 0);

SELECT ROW_COUNT() AS repaired;
```

在同一连接、同一事务内重新执行只读核对。若结果为空且 `repaired` 等于差异行数，执行
`COMMIT;`，否则执行 `ROLLBACK;` 并检查异常。提交后再次核对，再恢复写入。
修复不改动点赞关联、评论状态或通知，重复执行时已一致的记录不受影响。
