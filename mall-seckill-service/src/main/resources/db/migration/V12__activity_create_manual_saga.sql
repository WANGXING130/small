-- B-06 人工补偿方案：活动创建状态、失败信息与操作审计
ALTER TABLE `seckill_activity`
    ADD COLUMN `create_status` TINYINT NOT NULL DEFAULT 1
        COMMENT '0创建中 1已激活 2需人工处理 3已中止创建 4中止中' AFTER `status`,
    ADD COLUMN `last_error` VARCHAR(512) NULL AFTER `create_status`,
    ADD COLUMN `failed_at` DATETIME(3) NULL AFTER `last_error`,
    ADD COLUMN `failed_step` VARCHAR(32) NULL AFTER `failed_at`,
    ADD COLUMN `last_operator` BIGINT NULL AFTER `failed_step`,
    ADD COLUMN `last_operation` VARCHAR(32) NULL AFTER `last_operator`,
    ADD COLUMN `last_operation_at` DATETIME(3) NULL AFTER `last_operation`,
    ADD KEY `idx_create_status_created` (`create_status`, `created_at`);

-- 存量活动默认视为已激活；历史上遗留的 status=0 草稿标记为需人工处理
UPDATE `seckill_activity`
SET `create_status` = CASE WHEN `status` = 0 THEN 2 ELSE 1 END,
    `failed_step` = CASE WHEN `status` = 0 THEN 'LEGACY_DRAFT' ELSE NULL END,
    `last_error` = CASE WHEN `status` = 0 THEN 'legacy draft activity requires manual review' ELSE NULL END,
    `failed_at` = CASE WHEN `status` = 0 THEN NOW(3) ELSE NULL END;

-- trade 域：划拨预约墓碑。reserve 与 abort 通过该行锁串行化，避免 abort 后出现 late reserve。
-- 注意：本表属于 trade 域，单体合库阶段暂放 seckill 迁移目录；拆分 trade/commerce 时必须随 trade schema 迁移。
CREATE TABLE `seckill_allocation_reservation` (
    `activity_id` BIGINT UNSIGNED NOT NULL,
    `status`      TINYINT         NOT NULL COMMENT '1已占用/已划拨 2已中止',
    `version`     INT             NOT NULL DEFAULT 0,
    `created_at`  DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `updated_at`  DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`activity_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci
  COMMENT ='秒杀活动库存划拨预约状态（中止墓碑）';
