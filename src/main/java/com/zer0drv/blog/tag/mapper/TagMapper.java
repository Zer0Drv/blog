package com.zer0drv.blog.tag.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zer0drv.blog.tag.domain.Tag;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/**
 * @author Yoruhaki
 */
@Mapper
public interface TagMapper extends BaseMapper<Tag> {

    // uk_name 包含已删除记录。恢复时绕开 MP 默认附加的 deleted=0 条件。
    @Update("UPDATE tag SET deleted=0, name=#{name} WHERE name=#{name} AND deleted=1")
    int restoreByName(@Param("name") String name);
}