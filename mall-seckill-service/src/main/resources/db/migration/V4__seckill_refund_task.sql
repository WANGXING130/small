-- 秒杀退款 Redis 终态修复任务
CREATE TABLE `seckill_refund_task` (
    `id`            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `refund_no`     VARCHAR(32)     NOT NULL,
    `order_no`      VARCHAR(32)     NOT NULL,
    `attempt_id`    VARCHAR(64)     NOT NULL,
    `activity_id`   BIGINT UNSIGNED NOT NULL,
    `sku_id`        BIGINT UNSIGNED NOT NULL,
    `user_id`       BIGINT UNSIGNED NOT NULL,
    `status`        TINYINT         NOT NULL DEFAULT 0 COMMENT '0待处理 1成功 2失败/死信',
    `attempt_count` INT             NOT NULL DEFAULT 0,
    `next_retry_at` DATETIME(3)     NULL,
    `last_error`    VARCHAR(255)    NULL,
    `created_at`    DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `updated_at`    DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_refund_no` (`refund_no`),
    KEY `idx_status_retry` (`status`, `next_retry_at`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT ='秒杀退款状态修复任务';
