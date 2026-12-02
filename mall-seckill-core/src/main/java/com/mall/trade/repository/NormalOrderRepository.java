package com.mall.trade.repository;

import com.mall.trade.entity.NormalOrder;
import com.mall.trade.entity.NormalOrderItem;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public class NormalOrderRepository {

    private static final RowMapper<NormalOrder> ORDER_MAPPER = (rs, rowNum) -> new NormalOrder(
            rs.getLong("id"),
            rs.getString("order_no"),
            rs.getString("client_request_id"),
            rs.getLong("user_id"),
            rs.getInt("source"),
            rs.getBigDecimal("total_amount"),
            rs.getBigDecimal("pay_amount"),
            rs.getInt("status"),
            rs.getTimestamp("expire_time").toLocalDateTime());

    private static final RowMapper<NormalOrderItem> ITEM_MAPPER = (rs, rowNum) -> new NormalOrderItem(
            rs.getLong("sku_id"),
            rs.getInt("quantity"),
            rs.getBigDecimal("unit_price"));

    private final JdbcTemplate jdbc;

    public NormalOrderRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(String orderNo, String clientRequestId, long userId, int source,
                       BigDecimal totalAmount, BigDecimal payAmount, int status,
                       LocalDateTime expireTime) {
        jdbc.update("INSERT INTO oms_order(order_no, client_request_id, user_id, source, total_amount, "
                        + "pay_amount, status, expire_time) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                orderNo, clientRequestId, userId, source, totalAmount, payAmount, status,
                Timestamp.valueOf(expireTime));
    }

    public void insertItem(String orderNo, long skuId, int quantity, BigDecimal unitPrice) {
        jdbc.update("INSERT INTO oms_order_item(order_no, sku_id, quantity, unit_price) "
                + "VALUES (?, ?, ?, ?)", orderNo, skuId, quantity, unitPrice);
    }

    public Optional<NormalOrder> findByClientRequestId(long userId, String clientRequestId) {
        List<NormalOrder> list = jdbc.query(
                "SELECT * FROM oms_order WHERE user_id = ? AND client_request_id = ?",
                ORDER_MAPPER, userId, clientRequestId);
        return list.stream().findFirst();
    }

    /**
     * 该 SKU 是否存在待支付订单。
     */
    public boolean existsActiveBySku(long skuId) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM oms_order o JOIN oms_order_item i ON i.order_no = o.order_no "
                        + "WHERE i.sku_id = ? AND o.status = 0",
                Integer.class, skuId);
        return count != null && count > 0;
    }

    public Optional<NormalOrder> findByOrderNo(String orderNo) {
        List<NormalOrder> list = jdbc.query(
                "SELECT * FROM oms_order WHERE order_no = ?", ORDER_MAPPER, orderNo);
        return list.stream().findFirst();
    }

    public List<NormalOrderItem> findItems(String orderNo) {
        return jdbc.query("SELECT sku_id, quantity, unit_price FROM oms_order_item WHERE order_no = ? "
                + "ORDER BY id", ITEM_MAPPER, orderNo);
    }

    public int cancel(String orderNo) {
        return jdbc.update("UPDATE oms_order SET status = 2, cancel_time = NOW(3) "
                + "WHERE order_no = ? AND status = 0", orderNo);
    }

    public int markPaid(String orderNo) {
        return jdbc.update("UPDATE oms_order SET status = 1, pay_time = NOW(3) "
                + "WHERE order_no = ? AND status = 0 AND expire_time > NOW(3)", orderNo);
    }

    /**
     * 渠道支付成功回调用：只要订单仍待支付就置为已支付（过期由关单 Job 决定）。
     */
    public int markPaidByPayment(String orderNo) {
        return jdbc.update("UPDATE oms_order SET status = 1, pay_time = NOW(3) "
                + "WHERE order_no = ? AND status = 0", orderNo);
    }

    public List<NormalOrder> findExpired(LocalDateTime now, int limit) {
        return jdbc.query("SELECT * FROM oms_order WHERE status = 0 AND expire_time <= ? "
                + "ORDER BY expire_time LIMIT ?", ORDER_MAPPER, Timestamp.valueOf(now), limit);
    }
}
