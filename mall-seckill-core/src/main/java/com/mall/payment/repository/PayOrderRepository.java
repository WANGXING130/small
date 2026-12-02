package com.mall.payment.repository;

import com.mall.payment.entity.PayOrder;
import com.mall.payment.entity.PaymentAnomaly;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;

@Repository
public class PayOrderRepository {

    private static final RowMapper<PayOrder> MAPPER = (rs, rowNum) -> {
        Timestamp paidAt = rs.getTimestamp("paid_at");
        Timestamp createdAt = rs.getTimestamp("created_at");
        return new PayOrder(
                rs.getLong("id"),
                rs.getString("pay_no"),
                rs.getInt("biz_type"),
                rs.getString("order_no"),
                rs.getLong("user_id"),
                rs.getBigDecimal("amount"),
                rs.getString("channel"),
                rs.getInt("status"),
                rs.getString("channel_txn_no"),
                paidAt == null ? null : paidAt.toLocalDateTime(),
                createdAt == null ? null : createdAt.toLocalDateTime());
    };

    private final JdbcTemplate jdbc;

    public PayOrderRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(String payNo, int bizType, String orderNo, long userId,
                       BigDecimal amount, String channel) {
        jdbc.update("INSERT INTO pay_order(pay_no, biz_type, order_no, user_id, amount, channel, status) "
                        + "VALUES (?, ?, ?, ?, ?, ?, 0)",
                payNo, bizType, orderNo, userId, amount, channel);
    }

    public Optional<PayOrder> findByPayNo(String payNo) {
        List<PayOrder> list = jdbc.query("SELECT * FROM pay_order WHERE pay_no = ?", MAPPER, payNo);
        return list.stream().findFirst();
    }

    public Optional<PayOrder> findByBizOrder(int bizType, String orderNo) {
        List<PayOrder> list = jdbc.query(
                "SELECT * FROM pay_order WHERE biz_type = ? AND order_no = ?",
                MAPPER, bizType, orderNo);
        return list.stream().findFirst();
    }

    public int markPaid(String payNo, String channelTxnNo) {
        return jdbc.update("UPDATE pay_order SET status = 1, channel_txn_no = ?, paid_at = NOW(3) "
                + "WHERE pay_no = ? AND status = 0", channelTxnNo, payNo);
    }

    public int close(String payNo, String reason) {
        return jdbc.update("UPDATE pay_order SET status = 2, closed_at = NOW(3), fail_reason = ? "
                + "WHERE pay_no = ? AND status = 0", reason, payNo);
    }

    /**
     * 对账：已支付但业务订单不是已支付状态（含订单缺失）。
     */
    public List<PaymentAnomaly> findPaidAnomalies(int limit) {
        return jdbc.query(
                "SELECT p.pay_no, p.biz_type, p.order_no, p.amount, p.channel_txn_no, "
                        + "CASE p.biz_type WHEN 1 THEN o.status ELSE s.status END AS order_status "
                        + "FROM pay_order p "
                        + "LEFT JOIN oms_order o ON p.biz_type = 1 AND o.order_no = p.order_no "
                        + "LEFT JOIN seckill_order s ON p.biz_type = 2 AND s.order_no = p.order_no "
                        + "WHERE p.status = 1 AND ("
                        + "  (p.biz_type = 1 AND (o.order_no IS NULL OR o.status <> 1)) "
                        + "  OR (p.biz_type = 2 AND (s.order_no IS NULL OR s.status <> 1))"
                        + ") ORDER BY p.id LIMIT ?",
                (rs, rowNum) -> new PaymentAnomaly(
                        rs.getString("pay_no"),
                        rs.getInt("biz_type"),
                        rs.getString("order_no"),
                        rs.getBigDecimal("amount"),
                        rs.getString("channel_txn_no"),
                        rs.getObject("order_status", Integer.class)),
                limit);
    }
}
