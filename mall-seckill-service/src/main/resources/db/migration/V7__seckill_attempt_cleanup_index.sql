-- 清理 SQL 按 created_at 删除，旧索引 status/order_no 无查询使用，换成单索引
ALTER TABLE `seckill_attempt`
    DROP INDEX `idx_status_created`,
    DROP INDEX `idx_order_no`,
    ADD INDEX `idx_created` (`created_at`, `attempt_id`);
