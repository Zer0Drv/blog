package com.zer0drv.blog.category.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zer0drv.blog.category.domain.Category;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * @author Yoruhaki
 */
@Mapper
public interface CategoryMapper extends BaseMapper<Category> {
    /** 管理端改树时按主键顺序串行化，等待其他事务后读取最新父级。 */
    @Select("SELECT id, parent_id FROM category WHERE deleted=0 ORDER BY id FOR UPDATE")
    List<Category> lockTree();

    /** 写入文章分类引用或删除分类前，对同一行做当前读。 */
    @Select("SELECT id FROM category WHERE id=#{id} AND deleted=0 FOR UPDATE")
    Long lockActiveId(@Param("id") long id);
}
