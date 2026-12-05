package com.mall.seckill.service.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * 仅 local profile：在 Flyway 执行后按需创建演示账号。
 *
 * <p>V5 已删除 V3 中已知密码的种子账号，生产环境不会再自动出现 demo/admin；
 * 本机联调仍可通过 demo/demo123、admin/admin123 登录。</p>
 */
@Component
@Profile("local")
public class LocalDemoUserInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(LocalDemoUserInitializer.class);

    private final JdbcTemplate jdbc;
    private final PasswordEncoder passwordEncoder;

    public LocalDemoUserInitializer(JdbcTemplate jdbc, PasswordEncoder passwordEncoder) {
        this.jdbc = jdbc;
        this.passwordEncoder = passwordEncoder;
    }

    @Override
    public void run(ApplicationArguments args) {
        ensureUser(1L, "demo", "demo123", "USER");
        ensureUser(1000L, "admin", "admin123", "ADMIN");
    }

    /**
     * 用户名已存在时不覆盖，避免每次启动重置本地用户改过的密码。
     */
    private void ensureUser(long id, String username, String rawPassword, String role) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM app_user WHERE username = ?", Integer.class, username);
        if (count != null && count > 0) {
            return;
        }
        try {
            jdbc.update("INSERT INTO app_user(id, username, password_hash, role, status) "
                            + "VALUES (?, ?, ?, ?, 1)",
                    id, username, passwordEncoder.encode(rawPassword), role);
            log.warn("local demo user created. username={}, role={}", username, role);
        } catch (DuplicateKeyException e) {
            // 本地库 id 被其他用户占用时不要覆盖，提示手工处理即可
            log.warn("local demo user init skipped due to id/username conflict. username={}",
                    username, e);
        }
    }
}
