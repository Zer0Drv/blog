package com.zer0drv.blog.comment.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.zer0drv.blog.comment.domain.Comment;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * @author Yoruhaki
 */
@Mapper
public interface CommentMapper extends BaseMapper<Comment> {

    /**
     * P0 §2.4 评论回收站分页：查 deleted=1 的行。
     * MP 全局逻辑删除会自动拼 deleted=0，Wrapper 绕不过，必须手写 SQL（保留 keyword/articleId 过滤）。
     */
    @Select({"<script>",
            "SELECT * FROM `comment` WHERE deleted = 1",
            "<if test='keyword != null and keyword != \"\"'> AND content LIKE CONCAT('%', #{keyword}, '%')</if>",
            "<if test='articleId != null'> AND article_id = #{articleId}</if>",
            "ORDER BY id DESC",
            "</script>"})
    Page<Comment> pageTrash(Page<Comment> page, @Param("keyword") String keyword, @Param("articleId") Long articleId);

    /**
     * 点赞、取消和恢复均先锁评论，再访问点赞关联。点赞只锁未删除评论，取消允许回收站中的评论。
     */
    @Select("SELECT * FROM `comment` WHERE id = #{id} AND deleted = 0 FOR UPDATE")
    Comment selectForUpdate(@Param("id") long id);

    @Select("SELECT id FROM `comment` WHERE id = #{id} FOR UPDATE")
    Long lockAnyById(@Param("id") long id);

    /** 取消点赞走物理删除，扣减不能被逻辑删除条件过滤。 */
    @Update("UPDATE `comment` SET like_count = like_count - 1 WHERE id = #{id} AND like_count > 0")
    int decrementLikeCount(@Param("id") long id);

    /** 恢复前锁定回收站中的评论，找不到返回 null。 */
    @Select("SELECT * FROM `comment` WHERE id = #{id} AND deleted = 1 FOR UPDATE")
    Comment selectDeletedById(@Param("id") Long id);

    /**
     * 按 id 查评论（不区分 deleted），物理删除前存在性校验用
     */
    @Select("SELECT * FROM `comment` WHERE id = #{id}")
    Comment selectAnyById(@Param("id") Long id);

    /**
     * 恢复时按点赞关联校准历史偏差，避免先查后写覆盖并发更新。
     */
    @Update("""
            UPDATE `comment` c SET deleted = 0, status = 'NORMAL',
                like_count = (SELECT COUNT(*) FROM comment_like l WHERE l.comment_id = c.id)
            WHERE id = #{id} AND deleted = 1
            """)
    int restoreById(@Param("id") Long id);

    /**
     * 主评论恢复时连带恢复其 deleted=1 的回复
     * （已知近似：无法区分回复是随楼主删还是单独删，一律连带恢复）
     */
    @Update("""
            UPDATE `comment` c SET deleted = 0, status = 'NORMAL',
                like_count = (SELECT COUNT(*) FROM comment_like l WHERE l.comment_id = c.id)
            WHERE article_id = #{articleId} AND parent_id = #{rootId} AND deleted = 1
            """)
    int restoreRepliesByRootId(@Param("articleId") Long articleId, @Param("rootId") Long rootId);

    /**
     * 主评论全部回复的 id 列表（不区分 deleted，彻底删除时清理 comment_like 用）
     */
    @Select("SELECT id FROM `comment` WHERE parent_id = #{rootId}")
    List<Long> selectReplyIdsByRootId(@Param("rootId") Long rootId);

    /**
     * 物理删除评论本行（回收站「彻底删除」）
     */
    @Delete("DELETE FROM `comment` WHERE id = #{id}")
    int physicalDeleteById(@Param("id") Long id);

    /**
     * 物理删除主评论的全部回复（不区分 deleted）
     */
    @Delete("DELETE FROM `comment` WHERE parent_id = #{rootId}")
    int physicalDeleteRepliesByRootId(@Param("rootId") Long rootId);

    /**
     * 查文章的全部评论 id（含已逻辑删除；文章彻底删除时级联清评论点赞用，
     * 自 ArticleMapper 迁回——comment 表归本模块所有）
     */
    @Select("SELECT id FROM `comment` WHERE article_id = #{articleId}")
    List<Long> selectAllCommentIdsByArticleId(@Param("articleId") Long articleId);

    /**
     * 物理删除文章的全部评论（含已逻辑删除；文章彻底删除时级联，
     * 自 ArticleMapper 迁回——comment 表归本模块所有）
     */
    @Delete("DELETE FROM `comment` WHERE article_id = #{articleId}")
    int physicalDeleteCommentsByArticleId(@Param("articleId") Long articleId);
}
