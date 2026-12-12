package com.zer0drv.blog.category.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import com.zer0drv.blog.article.api.ArticleCategoryReferences;
import com.zer0drv.blog.category.domain.Category;
import com.zer0drv.blog.category.dto.CategorySaveDTO;
import com.zer0drv.blog.category.mapper.CategoryMapper;
import com.zer0drv.blog.category.service.CategoryService;
import com.zer0drv.blog.category.vo.CategoryVO;
import com.zer0drv.blog.common.exception.BusinessException;
import com.zer0drv.blog.common.response.StatusCode;
import io.github.linpeilie.Converter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * @author Yoruhaki
 */
@Service
@RequiredArgsConstructor
public class CategoryServiceImpl extends ServiceImpl<CategoryMapper, Category> implements CategoryService {

    /**
     * 根分类的 parent_id
     */
    private static final long ROOT_PARENT_ID = 0L;

    private final ArticleCategoryReferences articleReferences;
    private final Converter converter;

    @Override
    public List<CategoryVO> tree() {
        List<Category> categories = list();
        Map<Long, CategoryVO> nodeMap = new LinkedHashMap<>();
        for (Category category : categories) {
            CategoryVO node = converter.convert(category, CategoryVO.class);
            node.setChildren(new ArrayList<>());
            nodeMap.put(category.getId(), node);
        }
        List<CategoryVO> roots = new ArrayList<>();
        for (CategoryVO node : nodeMap.values()) {
            CategoryVO parent = Objects.nonNull(node.getParentId()) ? nodeMap.get(node.getParentId()) : null;
            if (Objects.nonNull(parent)) {
                parent.getChildren().add(node);
            } else {
                // parent_id = 0 或父分类已删除的视为根节点，避免数据悬空后整棵子树丢失
                roots.add(node);
            }
        }
        Comparator<CategoryVO> bySort = Comparator.comparing(
                node -> Objects.nonNull(node.getSort()) ? node.getSort() : 0);
        roots.sort(bySort);
        nodeMap.values().forEach(node -> node.getChildren().sort(bySort));
        return roots;
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Long create(CategorySaveDTO dto) {
        Category category = new Category();
        category.setName(dto.getName().trim());
        Long parent = dto.getParentId();
        category.setParentId(parent == null || parent == ROOT_PARENT_ID
                ? ROOT_PARENT_ID : checkedParent(lockParents(), parent, null));
        category.setSort(Objects.nonNull(dto.getSort()) ? dto.getSort() : 0);
        save(category);
        return category.getId();
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void update(Long id, CategorySaveDTO dto) {
        Map<Long, Long> parents = lockParents();
        if (!parents.containsKey(id)) {
            throw new BusinessException(StatusCode.CATEGORY_NOT_EXIST);
        }
        Category change = new Category();
        change.setId(id);
        change.setParentId(checkedParent(parents, dto.getParentId(), id));
        change.setName(dto.getName().trim());
        change.setSort(dto.getSort());
        updateById(change);
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void delete(Long id) {
        // 分类行是引用写入与删除的互斥点。先加锁，再查询最新提交的引用，不反向锁文章行。
        if (baseMapper.lockActiveId(id) == null) {
            throw new BusinessException(StatusCode.CATEGORY_NOT_EXIST);
        }
        long childCount = count(Wrappers.lambdaQuery(Category.class)
                .eq(Category::getParentId, id).eq(Category::getDeleted, 0));
        if (childCount > 0) {
            throw new BusinessException(StatusCode.CATEGORY_HAS_CHILDREN);
        }
        if (articleReferences.isReferenced(id)) {
            throw new BusinessException(StatusCode.CATEGORY_HAS_ARTICLES);
        }
        removeById(id);
    }

    private Map<Long, Long> lockParents() {
        Map<Long, Long> parents = new LinkedHashMap<>();
        for (Category category : baseMapper.lockTree()) {
            parents.put(category.getId(), category.getParentId());
        }
        return parents;
    }

    private static long checkedParent(Map<Long, Long> parents, Long parentId, Long selfId) {
        if (parentId == null || parentId == ROOT_PARENT_ID) {
            return ROOT_PARENT_ID;
        }
        var visited = new HashSet<Long>();
        for (Long current = parentId; current != ROOT_PARENT_ID; current = parents.get(current)) {
            if (current.equals(selfId) || !visited.add(current)) {
                throw new BusinessException(StatusCode.PARAM_INVALID.getCode(), "父分类不能是自身、后代或存在循环的分类");
            }
            if (!parents.containsKey(current)) {
                throw new BusinessException(StatusCode.CATEGORY_NOT_EXIST);
            }
        }
        return parentId;
    }
}
