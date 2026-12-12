package com.zer0drv.blog.it;

import com.zer0drv.blog.admin.service.AdminCommentService;
import com.zer0drv.blog.comment.service.CommentService;
import com.zer0drv.blog.comment.vo.CommentVO;
import com.zer0drv.blog.common.exception.BusinessException;
import com.zer0drv.blog.common.response.StatusCode;
import com.zer0drv.blog.interaction.service.InteractionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CommentLikeRestoreIntegrationTests extends IntegrationTestSupport {
    @Autowired private InteractionService interactions;
    @Autowired private AdminCommentService moderation;
    @Autowired private CommentService comments;
    @Autowired private TransactionTemplate transactions;

    private long author;
    private long article;
    private Jwt first;
    private Jwt second;

    @BeforeEach
    void seed() {
        author = seedUser(unique("author_"), "作者", "AUTHOR");
        article = seedArticle(author, unique("article_"), "PUBLISHED");
        first = reader();
        second = reader();
    }

    @Test
    void onlyLikeAndCountRollBackTogetherAndRestoreAtZeroAfterCommittedUnlike() {
        long root = comment(0);
        interactions.likeComment(root, first);
        moderation.delete(root);
        transactions.executeWithoutResult(tx -> {
            interactions.unlikeComment(root, first);
            assertCount(root, 0);
            tx.setRollbackOnly();
        });
        assertCount(root, 1);

        interactions.unlikeComment(root, first);
        moderation.restore(root);
        var restored = hot(first).getFirst();
        assertFalse(restored.getLiked());
        assertEquals(0, restored.getLikeCount());
        interactions.likeComment(root, first);
        assertCount(root, 1);
    }

    @Test
    void unlikeInTrashIsIdempotentAndHotOrderUsesOnlyRemainingLikes() {
        long root = comment(0);
        long newer = comment(0);
        interactions.likeComment(root, first);
        interactions.likeComment(root, first);
        interactions.likeComment(root, second);
        interactions.likeComment(newer, first);
        assertCount(root, 2);
        assertEquals(root, hot(first).getFirst().getId());

        moderation.delete(root);
        interactions.unlikeComment(root, first);
        interactions.unlikeComment(root, first);
        assertCount(root, 1);
        var error = assertThrows(BusinessException.class, () -> interactions.likeComment(root, first));
        assertEquals(StatusCode.COMMENT_NOT_EXIST.getCode(), error.getCode());
        assertCount(root, 1);

        moderation.restore(root);
        var restored = hot(first);
        assertEquals(List.of(newer, root), restored.stream().map(CommentVO::getId).toList());
        assertEquals(1, restored.getLast().getLikeCount());
        assertFalse(restored.getLast().getLiked());
        assertTrue(hot(second).getLast().getLiked());

        interactions.likeComment(root, first);
        assertCount(root, 2);
        assertEquals(root, hot(first).getFirst().getId());
        assertTrue(hot(first).getFirst().getLiked());
    }

    @Test
    void restoreRepairsHistoricalCountsForRootAndEachReply() {
        long root = comment(0);
        long reply = comment(root);
        long other = comment(root);
        interactions.likeComment(root, first);
        interactions.likeComment(reply, first);
        interactions.likeComment(other, second);
        moderation.delete(root);
        interactions.unlikeComment(reply, first);
        assertCount(reply, 0);

        // 模拟旧版本遗留的错误计数，分别覆盖零赞、已有赞和多条回复。
        jdbcTemplate.update("UPDATE `comment` SET like_count=9 WHERE article_id=?", article);
        moderation.restore(root);
        assertCount(root, 1);
        assertCount(reply, 0);
        assertCount(other, 1);
        var replies = comments.pageReplies(root, 1, 10, second).getRecords();
        assertEquals(List.of(0, 1), replies.stream().map(CommentVO::getLikeCount).toList());
        assertEquals(List.of(false, true), replies.stream().map(CommentVO::getLiked).toList());

        moderation.delete(other);
        jdbcTemplate.update("UPDATE `comment` SET like_count=0 WHERE id=?", other);
        interactions.unlikeComment(other, second);
        assertCount(other, 0);
        jdbcTemplate.update("UPDATE `comment` SET like_count=7 WHERE id=?", other);
        moderation.restore(other);
        assertCount(other, 0);
        assertCount(root, 1);
    }

    private Jwt reader() {
        long id = seedUser(unique("reader_"), "读者", "USER");
        Jwt reader = mock(Jwt.class);
        when(reader.getSubject()).thenReturn(Long.toString(id));
        return reader;
    }

    private long comment(long parent) {
        String content = unique("comment_");
        jdbcTemplate.update("INSERT INTO `comment` (article_id, user_id, parent_id, content) VALUES (?,?,?,?)",
                article, author, parent, content);
        return jdbcTemplate.queryForObject("SELECT id FROM `comment` WHERE article_id=? AND content=?",
                Long.class, article, content);
    }

    private List<CommentVO> hot(Jwt reader) {
        return comments.pageRootComments(article, "HOT", 1, 10, reader).getRecords();
    }

    private void assertCount(long id, int expected) {
        assertEquals(expected, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM comment_like WHERE comment_id=?", Integer.class, id));
        assertEquals(expected, jdbcTemplate.queryForObject(
                "SELECT like_count FROM `comment` WHERE id=?", Integer.class, id));
    }
}
