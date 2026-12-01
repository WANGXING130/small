-- 普通下单与库存划拨（模块化单体切片）

CREATE TABLE `product_sku` (
    `sku_id`     BIGINT UNSIGNED NOT NULL COMMENT 'SKU ID',
    `name`       VARCHAR(128)    NOT NULL,
    `price`      DECIMAL(10, 2)  NOT NULL,
    `status`     TINYINT         NOT NULL DEFAULT 1 COMMENT '1上架 0下架',
    `created_at` DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `updated_at` DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`sku_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT ='商品SKU';

CREATE TABLE `inv_stock` (
    `id`              BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `sku_id`          BIGINT UNSIGNED NOT NULL,
    `available_stock` INT             NOT NULL,
    `locked_stock`    INT             NOT NULL DEFAULT 0,
    `version`         INT             NOT NULL DEFAULT 0,
    `updated_at`      DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_sku` (`sku_id`),
    CONSTRAINT `chk_inv_stock_non_negative` CHECK (`available_stock` >= 0)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT ='普通库存';

CREATE TABLE `inv_stock_flow` (
    `id`           BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `sku_id`       BIGINT UNSIGNED NOT NULL,
    `biz_no`       VARCHAR(96)     NOT NULL,
    `biz_type`     TINYINT         NOT NULL COMMENT '1下单扣减 2取消回补 3划拨入 4划拨出',
    `quantity`     INT             NOT NULL,
    `before_stock` INT             NOT NULL,
    `after_stock`  INT             NOT NULL,
    `remark`       VARCHAR(255)    NULL,
    `created_at`   DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_biz_type` (`biz_no`, `biz_type`),
    KEY `idx_sku_created` (`sku_id`, `created_at`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT ='普通库存流水';

CREATE TABLE `oms_order` (
    `id`                BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `order_no`          VARCHAR(32)     NOT NULL,
    `client_request_id` VARCHAR(64)     NOT NULL,
    `user_id`           BIGINT UNSIGNED NOT NULL,
    `source`            TINYINT         NOT NULL DEFAULT 1 COMMENT '1普通 2秒杀',
    `total_amount`      DECIMAL(10, 2)  NOT NULL,
    `pay_amount`        DECIMAL(10, 2)  NOT NULL,
    `status`            TINYINT         NOT NULL DEFAULT 0 COMMENT '0待支付 1已支付 2已取消 3已退款',
    `expire_time`       DATETIME(3)     NOT NULL,
    `pay_time`          DATETIME(3)     NULL,
    `cancel_time`       DATETIME(3)     NULL,
    `created_at`        DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `updated_at`        DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_order_no` (`order_no`),
    UNIQUE KEY `uk_client_request` (`client_request_id`),
    KEY `idx_user_created` (`user_id`, `created_at`),
    KEY `idx_status_expire` (`status`, `expire_time`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT ='普通订单';

CREATE TABLE `oms_order_item` (
    `id`         BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `order_no`   VARCHAR(32)     NOT NULL,
    `sku_id`     BIGINT UNSIGNED NOT NULL,
    `quantity`   INT             NOT NULL,
    `unit_price` DECIMAL(10, 2)  NOT NULL,
    `created_at` DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_order_sku` (`order_no`, `sku_id`),
    KEY `idx_order_no` (`order_no`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT ='普通订单明细';
