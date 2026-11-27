-- 方案 A：
-- 1. request_id 重命名为服务端 attempt_id；
-- 2. 去掉“同用户同 SKU 永久唯一”约束，改为仅对进行中/已支付订单唯一，支持取消后重抢；
-- 3. 保留 attempt_id 唯一索引，用于消息幂等与追踪。

ALTER TABLE `seckill_order`
    CHANGE COLUMN `request_id` `attempt_id` VARCHAR(64) NOT NULL COMMENT '服务端尝试ID',
    DROP INDEX `uk_aid_sku_user`,
    ADD COLUMN `active_user_key` VARCHAR(64)
        GENERATED ALWAYS AS (
            CASE
                WHEN `status` IN (0, 1)
                    THEN CONCAT(`activity_id`, ':', `sku_id`, ':', `user_id`)
                ELSE NULL
                END
            ) STORED COMMENT '仅进行中/已支付订单唯一键',
    ADD UNIQUE KEY `uk_active_user` (`active_user_key`);

ALTER TABLE `seckill_order` RENAME INDEX `uk_request_id` TO `uk_attempt_id`;
