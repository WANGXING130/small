package com.mall.seckill.core.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class StockFlowRepository {

    private final JdbcTemplate jdbc;

    public StockFlowRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * bizType: 1 扣减、2 回补、3 划拨入、4 划拨出、5 对账修复。
     */
    public void insert(long activityId, long skuId, String bizNo, int bizType,
                       int quantity, int beforeStock, int afterStock, String remark) {
        jdbc.update("INSERT INTO stock_flow(activity_id, sku_id, biz_no, biz_type, quantity, "
                        + "before_stock, after_stock, remark) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                activityId, skuId, bizNo, bizType, quantity, beforeStock, afterStock, remark);
    }
}
