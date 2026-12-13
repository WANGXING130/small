-- 事务性 outbox：建单事务内写事件，Job relay 投递延迟关单消息
CREATE TABLE `outbox_event` (
    `id`            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `event_id`      VARCHAR(64)     NOT NULL,
    `event_type`    VARCHAR(64)     NOT NULL,
    `payload`       TEXT            NOT NULL,
    `status`        TINYINT         NOT NULL DEFAULT 0 COMMENT '0待投递 1已投递 2死信',
    `retry_count`   INT             NOT NULL DEFAULT 0,
    `next_retry_at` DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `last_error`    VARCHAR(255)    NULL,
    `created_at`    DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `sent_at`       DATETIME(3)     NULL,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_event_id` (`event_id`),
    KEY `idx_status_retry` (`status`, `next_retry_at`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT ='事务性 outbox';
