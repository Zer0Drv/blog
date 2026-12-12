package com.zer0drv.blog.admin.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zer0drv.blog.admin.domain.SensitiveWord;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * @author Yoruhaki
 */
@Mapper
public interface SensitiveWordMapper extends BaseMapper<SensitiveWord> {

    // uk_word 同时约束有效和已删的词。并发重复添加只激活同一条记录。
    @Insert("INSERT INTO sensitive_word (word) VALUES (#{word}) ON DUPLICATE KEY UPDATE deleted=0")
    void addOrRestore(@Param("word") String word);
}
