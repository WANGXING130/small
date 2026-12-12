-- 秒杀 attempt 抢占表：消费者建单和恢复 Job 判失败都向同一行 CAS
CREATE TABLE `seckill_attempt` (
    `attempt_id`  VARCHAR(64)     NOT NULL,
    `activity_id` BIGINT UNSIGNED NOT NULL,
    `sku_id`      BIGINT UNSIGNED NOT NULL,
    `user_id`     BIGINT UNSIGNED NOT NULL,
    `status`      TINYINT         NOT NULL COMMENT '1已建单 2已失败',
    `order_no`    VARCHAR(32)     NULL,
    `created_at`  DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `updated_at`  DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
                                  ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`attempt_id`),
    KEY `idx_status_created` (`status`, `created_at`),
    KEY `idx_order_no` (`order_no`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT ='秒杀 attempt 抢占';
