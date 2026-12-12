package com.mall.seckill.core.repository;

import com.mall.seckill.core.entity.SeckillStock;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public class SeckillStockRepository {

    private static final RowMapper<SeckillStock> MAPPER = (rs, rowNum) -> new SeckillStock(
            rs.getLong("id"),
            rs.getLong("activity_id"),
            rs.getLong("sku_id"),
            rs.getInt("stock"),
            rs.getInt("sold"));

    private final JdbcTemplate jdbc;

    public SeckillStockRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(long activityId, long skuId, int stock) {
        jdbc.update("INSERT INTO seckill_stock(activity_id, sku_id, stock, sold, version) "
                + "VALUES (?, ?, ?, 0, 0)", activityId, skuId, stock);
    }

    public Optional<SeckillStock> find(long activityId, long skuId) {
        List<SeckillStock> list = jdbc.query(
                "SELECT id, activity_id, sku_id, stock, sold FROM seckill_stock "
                        + "WHERE activity_id = ? AND sku_id = ?",
                MAPPER, activityId, skuId);
        return list.stream().findFirst();
    }

    /**
     * DB 权威扣减，返回受影响行数；0 表示库存不足或行不存在。
     */
    public int deduct(long activityId, long skuId, int quantity) {
        return jdbc.update("UPDATE seckill_stock "
                        + "SET stock = stock - ?, sold = sold + ?, version = version + 1 "
                        + "WHERE activity_id = ? AND sku_id = ? AND stock >= ?",
                quantity, quantity, activityId, skuId, quantity);
    }

    /**
     * 关单回补，返回受影响行数；0 表示库存行不存在。
     */
    public int restore(long activityId, long skuId, int quantity) {
        return jdbc.update("UPDATE seckill_stock "
                        + "SET stock = stock + ?, sold = GREATEST(sold - ?, 0), version = version + 1 "
                        + "WHERE activity_id = ? AND sku_id = ?",
                quantity, quantity, activityId, skuId);
    }

    /**
     * 活动结束回收时锁定库存行，避免与在途消费者并发。
     */
    public Optional<SeckillStock> findForUpdate(long activityId, long skuId) {
        List<SeckillStock> list = jdbc.query(
                "SELECT id, activity_id, sku_id, stock, sold FROM seckill_stock "
                        + "WHERE activity_id = ? AND sku_id = ? FOR UPDATE",
                MAPPER, activityId, skuId);
        return list.stream().findFirst();
    }

    /**
     * 回收事务的第一步：一次性锁住活动下所有库存行。
     * 这样后续“是否还有未支付订单”的普通查询会建立在上锁之后的快照上，
     * 不会漏掉等待锁期间已提交的新订单。
     */
    public List<SeckillStock> findAllForUpdate(long activityId) {
        return jdbc.query(
                "SELECT id, activity_id, sku_id, stock, sold FROM seckill_stock "
                        + "WHERE activity_id = ? ORDER BY sku_id FOR UPDATE",
                MAPPER, activityId);
    }

    public int clearStock(long activityId, long skuId) {
        return jdbc.update("UPDATE seckill_stock SET stock = 0, version = version + 1 "
                + "WHERE activity_id = ? AND sku_id = ?", activityId, skuId);
    }
}
