package com.mall.trade.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class StockAllocationRepository {

    private final JdbcTemplate jdbc;

    public StockAllocationRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * direction: 1 普通→秒杀；2 秒杀→普通。
     */
    public void insert(long activityId, long skuId, String bizNo, int direction, int quantity) {
        jdbc.update("INSERT INTO stock_allocation(activity_id, sku_id, biz_no, direction, quantity, status) "
                + "VALUES (?, ?, ?, ?, ?, 1)", activityId, skuId, bizNo, direction, quantity);
    }

    /**
     * 该 SKU 是否仍被未回收的秒杀活动占用。
     */
    public boolean existsUnrecycledBySku(long skuId) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM stock_allocation sa "
                        + "JOIN seckill_activity a ON a.id = sa.activity_id "
                        + "WHERE sa.sku_id = ? AND sa.direction = 1 AND a.stock_recycled = 0",
                Integer.class, skuId);
        return count != null && count > 0;
    }
}
