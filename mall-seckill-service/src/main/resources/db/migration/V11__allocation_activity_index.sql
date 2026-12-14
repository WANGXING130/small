-- B-06：划拨幂等查询与活动恢复都按 (activity_id, direction) 扫描
CREATE INDEX `idx_allocation_activity_direction`
    ON `stock_allocation` (`activity_id`, `direction`);
