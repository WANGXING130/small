package com.mall.trade.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class InvStockFlowRepository {

    private final JdbcTemplate jdbc;

    public InvStockFlowRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * bizType: 1 下单扣减、2 取消回补、3 划拨入、4 划拨出。
     */
    public void insert(long skuId, String bizNo, int bizType, int quantity,
                       int beforeStock, int afterStock, String remark) {
        jdbc.update("INSERT INTO inv_stock_flow(sku_id, biz_no, biz_type, quantity, before_stock, "
                        + "after_stock, remark) VALUES (?, ?, ?, ?, ?, ?, ?)",
                skuId, bizNo, bizType, quantity, beforeStock, afterStock, remark);
    }
}
