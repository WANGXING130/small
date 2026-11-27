-- 秒杀核心表结构（MySQL 8.0）

CREATE TABLE `seckill_activity` (
    `id`                      BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '活动ID',
    `name`                    VARCHAR(128)    NOT NULL COMMENT '活动名称',
    `start_time`              DATETIME(3)     NOT NULL COMMENT '开始时间',
    `end_time`                DATETIME(3)     NOT NULL COMMENT '结束时间',
    `status`                  TINYINT         NOT NULL DEFAULT 0 COMMENT '0草稿 1待开始 2进行中 3已结束 4已取消',
    `preheat_status`          TINYINT         NOT NULL DEFAULT 0 COMMENT '0未预热 1预热中 2已预热 3预热失败',
    `pay_timeout_sec`         INT             NOT NULL DEFAULT 900 COMMENT '支付超时秒数',
    `release_quota_on_cancel` TINYINT         NOT NULL DEFAULT 1 COMMENT '取消是否释放名额',
    `version`                 INT             NOT NULL DEFAULT 0,
    `created_by`              BIGINT          NOT NULL DEFAULT 0,
    `created_at`              DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `updated_at`              DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`id`),
    KEY `idx_status_start` (`status`, `start_time`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT ='秒杀活动';

CREATE TABLE `seckill_sku` (
    `id`             BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `activity_id`    BIGINT UNSIGNED NOT NULL,
    `sku_id`         BIGINT UNSIGNED NOT NULL,
    `seckill_price`  DECIMAL(10, 2)  NOT NULL,
    `total_stock`    INT             NOT NULL COMMENT '划拨库存',
    `limit_per_user` TINYINT         NOT NULL DEFAULT 1 COMMENT '每人限购，本期固定1',
    `status`         TINYINT         NOT NULL DEFAULT 1 COMMENT '1启用 0停用',
    `created_at`     DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `updated_at`     DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_aid_sku` (`activity_id`, `sku_id`),
    KEY `idx_sku` (`sku_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT ='秒杀商品';

CREATE TABLE `seckill_stock` (
    `id`          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `activity_id` BIGINT UNSIGNED NOT NULL,
    `sku_id`      BIGINT UNSIGNED NOT NULL,
    `stock`       INT             NOT NULL COMMENT '剩余库存',
    `sold`        INT             NOT NULL DEFAULT 0 COMMENT '已售（含待支付）',
    `version`     INT             NOT NULL DEFAULT 0,
    `updated_at`  DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_aid_sku` (`activity_id`, `sku_id`),
    CONSTRAINT `chk_stock_non_negative` CHECK (`stock` >= 0)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT ='秒杀库存';

CREATE TABLE `seckill_order` (
    `id`            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `order_no`      VARCHAR(32)     NOT NULL COMMENT '订单号',
    `request_id`    VARCHAR(64)     NOT NULL COMMENT '客户端请求ID',
    `activity_id`   BIGINT UNSIGNED NOT NULL,
    `sku_id`        BIGINT UNSIGNED NOT NULL,
    `user_id`       BIGINT UNSIGNED NOT NULL,
    `quantity`      INT             NOT NULL DEFAULT 1,
    `seckill_price` DECIMAL(10, 2)  NOT NULL,
    `pay_amount`    DECIMAL(10, 2)  NOT NULL,
    `status`        TINYINT         NOT NULL DEFAULT 0 COMMENT '0待支付 1已支付 2已取消 3已退款',
    `expire_time`   DATETIME(3)     NOT NULL,
    `pay_time`      DATETIME(3)     NULL,
    `cancel_time`   DATETIME(3)     NULL,
    `cancel_reason` VARCHAR(64)     NULL,
    `created_at`    DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `updated_at`    DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_order_no` (`order_no`),
    UNIQUE KEY `uk_request_id` (`request_id`),
    UNIQUE KEY `uk_aid_sku_user` (`activity_id`, `sku_id`, `user_id`),
    KEY `idx_user_created` (`user_id`, `created_at`),
    KEY `idx_status_expire` (`status`, `expire_time`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT ='秒杀订单';

CREATE TABLE `stock_flow` (
    `id`           BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `activity_id`  BIGINT UNSIGNED NOT NULL,
    `sku_id`       BIGINT UNSIGNED NOT NULL,
    `biz_no`       VARCHAR(64)     NOT NULL COMMENT '业务单号',
    `biz_type`     TINYINT         NOT NULL COMMENT '1扣减 2回补 3划拨入 4划拨出 5对账修复',
    `quantity`     INT             NOT NULL,
    `before_stock` INT             NOT NULL,
    `after_stock`  INT             NOT NULL,
    `remark`       VARCHAR(255)    NULL,
    `created_at`   DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_biz_type` (`biz_no`, `biz_type`),
    KEY `idx_aid_sku_created` (`activity_id`, `sku_id`, `created_at`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT ='库存流水';

CREATE TABLE `stock_allocation` (
    `id`          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    `activity_id` BIGINT UNSIGNED NOT NULL,
    `sku_id`      BIGINT UNSIGNED NOT NULL,
    `biz_no`      VARCHAR(64)     NOT NULL COMMENT '划拨业务号，幂等键',
    `direction`   TINYINT         NOT NULL COMMENT '1普通→秒杀 2秒杀→普通',
    `quantity`    INT             NOT NULL,
    `status`      TINYINT         NOT NULL DEFAULT 0 COMMENT '0初始化 1成功 2失败',
    `created_at`  DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_biz_no` (`biz_no`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT ='库存划拨记录';
