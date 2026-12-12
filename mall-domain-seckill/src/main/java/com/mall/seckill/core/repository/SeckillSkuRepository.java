package com.mall.seckill.core.repository;

import com.mall.seckill.core.entity.SeckillSku;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

@Repository
public class SeckillSkuRepository {

    private static final String COLUMNS =
            "id, activity_id, sku_id, seckill_price, total_stock, limit_per_user, status";

    private static final RowMapper<SeckillSku> MAPPER = (rs, rowNum) -> new SeckillSku(
            rs.getLong("id"),
            rs.getLong("activity_id"),
            rs.getLong("sku_id"),
            rs.getBigDecimal("seckill_price"),
            rs.getInt("total_stock"),
            rs.getInt("limit_per_user"),
            rs.getInt("status"));

    private final JdbcTemplate jdbc;

    public SeckillSkuRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public long insert(long activityId, long skuId, BigDecimal seckillPrice, int totalStock) {
        jdbc.update("INSERT INTO seckill_sku(activity_id, sku_id, seckill_price, total_stock, "
                        + "limit_per_user, status) VALUES (?, ?, ?, ?, 1, 1)",
                activityId, skuId, seckillPrice, totalStock);
        return skuId;
    }

    public List<SeckillSku> findByActivityId(long activityId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM seckill_sku WHERE activity_id = ? ORDER BY id",
                MAPPER, activityId);
    }

    public Optional<SeckillSku> findByActivityIdAndSkuId(long activityId, long skuId) {
        List<SeckillSku> list = jdbc.query(
                "SELECT " + COLUMNS + " FROM seckill_sku WHERE activity_id = ? AND sku_id = ?",
                MAPPER, activityId, skuId);
        return list.stream().findFirst();
    }
}
