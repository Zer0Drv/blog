package com.zer0drv.blog.tag.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import com.zer0drv.blog.article.api.ArticleTagMaintenance;
import com.zer0drv.blog.common.exception.BusinessException;
import com.zer0drv.blog.common.response.StatusCode;
import com.zer0drv.blog.tag.api.TagCatalog;
import com.zer0drv.blog.tag.domain.Tag;
import com.zer0drv.blog.tag.dto.TagSaveDTO;
import com.zer0drv.blog.tag.mapper.TagMapper;
import com.zer0drv.blog.tag.service.TagService;
import com.zer0drv.blog.tag.vo.TagVO;
import io.github.linpeilie.Converter;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;

/**
 * @author Yoruhaki
 */
@Service
@RequiredArgsConstructor
public class TagServiceImpl extends ServiceImpl<TagMapper, Tag> implements TagService, TagCatalog {

    private final ArticleTagMaintenance articleTagMaintenance;
    private final Converter converter;

    @Override
    public List<TagVO> listAll() {
        return list(Wrappers.lambdaQuery(Tag.class).orderByAsc(Tag::getId)).stream()
                .map(tag -> converter.convert(tag, TagVO.class))
                .toList();
    }

    @Override
    public List<String> namesByIds(List<Long> ids) {
        return baseMapper.selectByIds(ids).stream().map(Tag::getName).toList();
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Long create(TagSaveDTO dto) {
        return resolve(dto.getName().trim(), false);
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public long resolveForImport(String name) {
        return resolve(name.trim(), true);
    }

    private long resolve(String name, boolean reuseActive) {
        boolean restored = baseMapper.restoreByName(name) == 1;
        Tag existing = findByName(name);
        if (existing != null) {
            if (!restored && !reuseActive) {
                throw new BusinessException(StatusCode.TAG_EXISTS);
            }
            return existing.getId();
        }

        Tag tag = new Tag();
        tag.setName(name);
        try {
            save(tag);
            return tag.getId();
        } catch (DuplicateKeyException conflict) {
            // 并发创建同名标签，READ_COMMITTED 让导入看到已提交的获胜行。
            if (reuseActive) {
                Tag winner = findByName(name);
                if (winner != null) {
                    return winner.getId();
                }
            }
            throw new BusinessException(StatusCode.TAG_EXISTS);
        }
    }

    private Tag findByName(String name) {
        return getOne(Wrappers.lambdaQuery(Tag.class).eq(Tag::getName, name));
    }

    @Override
    public void update(Long id, TagSaveDTO dto) {
        Tag tag = requireTag(id);
        String name = dto.getName().trim();
        if (count(Wrappers.lambdaQuery(Tag.class).eq(Tag::getName, name).ne(Tag::getId, id)) > 0) {
            throw new BusinessException(StatusCode.TAG_EXISTS);
        }
        tag.setName(name);
        try {
            updateById(tag);
        } catch (DuplicateKeyException conflict) {
            // 同名的软删记录仍占用唯一键，改名不能替换原 ID。
            throw new BusinessException(StatusCode.TAG_EXISTS);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id) {
        requireTag(id);
        removeById(id);
        // 清理文章-标签关联（关联表归 article 模块，经 article.api 端口物理删除）
        articleTagMaintenance.unlinkTag(id);
    }

    private Tag requireTag(Long id) {
        Tag tag = getById(id);
        if (Objects.isNull(tag)) {
            throw new BusinessException(StatusCode.TAG_NOT_EXIST);
        }
        return tag;
    }
}
