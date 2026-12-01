-- 秒杀活动结束库存回收标记
ALTER TABLE `seckill_activity`
    ADD COLUMN `stock_recycled` TINYINT NOT NULL DEFAULT 0 COMMENT '0未回收 1已回收' AFTER `preheat_status`,
    ADD COLUMN `recycled_at` DATETIME(3) NULL COMMENT '回收时间' AFTER `stock_recycled`;
