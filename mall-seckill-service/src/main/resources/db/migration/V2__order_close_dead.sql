-- 延迟关单死信记录
CREATE TABLE `order_close_dead` (
    `id`         BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `msg_id`     VARCHAR(64)     NOT NULL,
    `topic`      VARCHAR(128)    NOT NULL,
    `biz_type`   TINYINT         NOT NULL COMMENT '1普通订单 2秒杀订单',
    `order_no`   VARCHAR(32)     NULL,
    `payload`    TEXT            NULL,
    `reason`     VARCHAR(255)    NULL,
    `created_at` DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_msg_id` (`msg_id`),
    KEY `idx_order_no` (`order_no`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT ='延迟关单死信';
