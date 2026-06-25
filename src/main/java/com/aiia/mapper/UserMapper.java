package com.aiia.mapper;

import com.aiia.entity.User;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * user 表 Mapper
 */
@Mapper
public interface UserMapper extends BaseMapper<User> {
}
