-- activity-based cleanup：按 activity_id 关联 seckill_activity.end_time 后按 created_at 排序删除
ALTER TABLE `seckill_attempt`
    ADD INDEX `idx_attempt_activity_created` (`activity_id`, `created_at`);
