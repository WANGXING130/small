package com.mall.trade.repository;

import com.mall.trade.entity.InvStock;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public class InvStockRepository {

    private static final RowMapper<InvStock> MAPPER = (rs, rowNum) -> new InvStock(
            rs.getLong("sku_id"),
            rs.getInt("available_stock"),
            rs.getInt("locked_stock"));

    private final JdbcTemplate jdbc;

    public InvStockRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void setStock(long skuId, int stock) {
        jdbc.update("INSERT INTO inv_stock(sku_id, available_stock, locked_stock, version) "
                        + "VALUES (?, ?, 0, 0) ON DUPLICATE KEY UPDATE available_stock = ?, "
                        + "locked_stock = 0, version = version + 1",
                skuId, stock, stock);
    }

    public void ensureStock(long skuId, int stock) {
        jdbc.update("INSERT IGNORE INTO inv_stock(sku_id, available_stock, locked_stock, version) "
                + "VALUES (?, ?, 0, 0)", skuId, stock);
    }

    public Optional<InvStock> find(long skuId) {
        List<InvStock> list = jdbc.query(
                "SELECT sku_id, available_stock, locked_stock FROM inv_stock WHERE sku_id = ?",
                MAPPER, skuId);
        return list.stream().findFirst();
    }

    public int deduct(long skuId, int quantity) {
        return jdbc.update("UPDATE inv_stock SET available_stock = available_stock - ?, "
                        + "version = version + 1 WHERE sku_id = ? AND available_stock >= ?",
                quantity, skuId, quantity);
    }

    public int restore(long skuId, int quantity) {
        return jdbc.update("UPDATE inv_stock SET available_stock = available_stock + ?, "
                + "version = version + 1 WHERE sku_id = ?", quantity, skuId);
    }
}
