package com.mall.seckill.service.auth.repository;

import com.mall.seckill.service.auth.AppUser;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public class AppUserRepository {

    private static final RowMapper<AppUser> MAPPER = (rs, rowNum) -> new AppUser(
            rs.getLong("id"),
            rs.getString("username"),
            rs.getString("password_hash"),
            rs.getString("role"),
            rs.getInt("status"));

    private final JdbcTemplate jdbc;

    public AppUserRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<AppUser> findByUsername(String username) {
        List<AppUser> users = jdbc.query(
                "SELECT id, username, password_hash, role, status FROM app_user WHERE username = ?",
                MAPPER, username);
        return users.stream().findFirst();
    }

    public int countByUsername(String username) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM app_user WHERE username = ?", Integer.class, username);
        return count == null ? 0 : count;
    }

    public void insert(long id, String username, String passwordHash, String role) {
        jdbc.update("INSERT INTO app_user(id, username, password_hash, role, status) "
                        + "VALUES (?, ?, ?, ?, 1)",
                id, username, passwordHash, role);
    }
}
