CREATE TABLE `app_user` (
    `id`            BIGINT UNSIGNED NOT NULL,
    `username`      VARCHAR(64)     NOT NULL,
    `password_hash` VARCHAR(100)    NOT NULL COMMENT 'BCrypt',
    `role`          VARCHAR(16)     NOT NULL COMMENT 'USER / ADMIN',
    `status`        TINYINT         NOT NULL DEFAULT 1 COMMENT '1启用 0停用',
    `created_at`    DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_username` (`username`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT ='登录用户';

-- 本地演示账号：demo/demo123（USER）、admin/admin123（ADMIN）
INSERT INTO `app_user` (`id`, `username`, `password_hash`, `role`, `status`)
VALUES (1, 'demo', '$2b$12$FOADLtKMAnB06NkszXEc9ON0j939KoxcZCAQTbLXSJpdgbsNu7Kwe', 'USER', 1),
       (1000, 'admin', '$2b$12$ywHju0h08Mg8cq7ylVpprOGmq7POVeBc1AoHW7S1X984mjZBpLVmC', 'ADMIN', 1);
