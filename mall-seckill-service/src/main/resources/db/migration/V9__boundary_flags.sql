-- 消除跨域 JOIN：划拨记录自持回收标志，活动自持划拨标志
ALTER TABLE stock_allocation
    ADD COLUMN recycled TINYINT NOT NULL DEFAULT 0 COMMENT '0未回收 1已回收';

UPDATE stock_allocation sa
    JOIN seckill_activity a ON a.id = sa.activity_id
SET sa.recycled = 1
WHERE sa.direction = 1 AND a.stock_recycled = 1;

ALTER TABLE seckill_activity
    ADD COLUMN allocated TINYINT NOT NULL DEFAULT 0 COMMENT '0未划拨 1已划拨';

UPDATE seckill_activity a
SET a.allocated = 1
WHERE EXISTS (
    SELECT 1 FROM stock_allocation sa
    WHERE sa.activity_id = a.id AND sa.direction = 1
);
