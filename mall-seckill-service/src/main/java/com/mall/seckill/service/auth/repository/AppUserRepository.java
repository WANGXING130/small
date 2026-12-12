package com.mall.seckill.service.auth.repository;

import com.mall.seckill.service.auth.AppUser;
import com.mall.seckill.service.auth.repository.mapper.AppUserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

import java.util.Optional;

/**
 * 登录用户仓储：对外保留原 JdbcTemplate 仓储的 API，内部委托 MyBatis mapper。
 */
@Repository
@RequiredArgsConstructor
public class AppUserRepository {

    private final AppUserMapper mapper;

    public Optional<AppUser> findByUsername(String username) {
        return Optional.ofNullable(mapper.findByUsername(username));
    }

    public int countByUsername(String username) {
        return mapper.countByUsername(username);
    }

    public void insert(long id, String username, String passwordHash, String role) {
        mapper.insert(id, username, passwordHash, role);
    }
}
