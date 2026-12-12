package com.mall.trade.repository;

import com.mall.trade.entity.ProductSku;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

@Repository
public class ProductSkuRepository {

    private static final RowMapper<ProductSku> MAPPER = (rs, rowNum) -> new ProductSku(
            rs.getLong("sku_id"),
            rs.getString("name"),
            rs.getBigDecimal("price"),
            rs.getInt("status"));

    private final JdbcTemplate jdbc;

    public ProductSkuRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * 初始化 SKU：已存在时只更新名称/价格，不覆盖 status，避免把已下架商品重新上架。
     */
    public void upsert(long skuId, String name, BigDecimal price) {
        jdbc.update("INSERT INTO product_sku(sku_id, name, price, status) VALUES (?, ?, ?, 1) "
                        + "ON DUPLICATE KEY UPDATE name = VALUES(name), price = VALUES(price)",
                skuId, name, price);
    }

    public Optional<ProductSku> findById(long skuId) {
        List<ProductSku> list = jdbc.query(
                "SELECT sku_id, name, price, status FROM product_sku WHERE sku_id = ?", MAPPER, skuId);
        return list.stream().findFirst();
    }
}
