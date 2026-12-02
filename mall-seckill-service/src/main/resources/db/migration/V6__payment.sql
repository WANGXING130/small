-- 支付单：普通订单/秒杀订单共用，业务订单与支付单一一对应
CREATE TABLE `pay_order` (
    `id`             BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `pay_no`         VARCHAR(32)     NOT NULL,
    `biz_type`       TINYINT         NOT NULL COMMENT '1普通订单 2秒杀订单',
    `order_no`       VARCHAR(32)     NOT NULL,
    `user_id`        BIGINT UNSIGNED NOT NULL,
    `amount`         DECIMAL(10, 2)  NOT NULL,
    `channel`        VARCHAR(16)     NOT NULL,
    `status`         TINYINT         NOT NULL DEFAULT 0 COMMENT '0待支付 1已支付 2已关闭 3失败',
    `channel_txn_no` VARCHAR(64)     NULL COMMENT '渠道交易号',
    `paid_at`        DATETIME(3)     NULL,
    `closed_at`      DATETIME(3)     NULL,
    `fail_reason`    VARCHAR(255)    NULL,
    `created_at`     DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `updated_at`     DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_pay_no` (`pay_no`),
    UNIQUE KEY `uk_biz_order` (`biz_type`, `order_no`),
    UNIQUE KEY `uk_channel_txn` (`channel`, `channel_txn_no`),
    KEY `idx_status_created` (`status`, `created_at`),
    KEY `idx_user_created` (`user_id`, `created_at`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT ='支付单';
