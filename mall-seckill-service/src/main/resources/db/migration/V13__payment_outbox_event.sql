-- 支付退款事务后补偿 outbox：退款事务内落库，事务提交后由 relay 调用外部/跨域端口
CREATE TABLE `payment_outbox_event` (
    `id`            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `event_id`      VARCHAR(64)     NOT NULL,
    `event_type`    VARCHAR(64)     NOT NULL,
    `payload`       TEXT            NOT NULL,
    `status`        TINYINT         NOT NULL DEFAULT 0 COMMENT '0待处理 1已处理 2死信',
    `retry_count`   INT             NOT NULL DEFAULT 0,
    `next_retry_at` DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `last_error`    VARCHAR(255)    NULL,
    `created_at`    DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `sent_at`       DATETIME(3)     NULL,
    `claimed_by`    VARCHAR(64)     NULL,
    `claimed_at`    DATETIME(3)     NULL,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_event_id` (`event_id`),
    KEY `idx_status_retry` (`status`, `next_retry_at`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT ='支付退款补偿 outbox';
