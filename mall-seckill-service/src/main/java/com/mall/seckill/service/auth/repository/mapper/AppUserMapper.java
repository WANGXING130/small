package com.mall.seckill.service.auth.repository.mapper;

import com.mall.seckill.service.auth.AppUser;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 登录用户 MyBatis 映射。SQL 见同包 AppUserMapper.xml。
 */
@Mapper
public interface AppUserMapper {

    AppUser findByUsername(@Param("username") String username);

    int countByUsername(@Param("username") String username);

    int insert(@Param("id") long id,
               @Param("username") String username,
               @Param("passwordHash") String passwordHash,
               @Param("role") String role);
}
