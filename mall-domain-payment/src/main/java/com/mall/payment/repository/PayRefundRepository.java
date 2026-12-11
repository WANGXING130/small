package com.mall.payment.repository;

import com.mall.payment.entity.PayRefund;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;

@Repository
public class PayRefundRepository {

    private static final RowMapper<PayRefund> MAPPER = (rs, rowNum) -> {
        Timestamp createdAt = rs.getTimestamp("created_at");
        return new PayRefund(
                rs.getLong("id"),
                rs.getString("refund_no"),
                rs.getString("pay_no"),
                rs.getInt("biz_type"),
                rs.getString("order_no"),
                rs.getLong("user_id"),
                rs.getBigDecimal("amount"),
                rs.getString("reason"),
                rs.getInt("status"),
                createdAt == null ? null : createdAt.toLocalDateTime());
    };

    private final JdbcTemplate jdbc;

    public PayRefundRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(String refundNo, String payNo, int bizType, String orderNo, long userId,
                       BigDecimal amount, String reason) {
        jdbc.update("INSERT INTO pay_refund(refund_no, pay_no, biz_type, order_no, user_id, amount, "
                        + "reason, status) VALUES (?, ?, ?, ?, ?, ?, ?, 1)",
                refundNo, payNo, bizType, orderNo, userId, amount, reason);
    }

    public Optional<PayRefund> findByPayNo(String payNo) {
        List<PayRefund> list = jdbc.query(
                "SELECT id, refund_no, pay_no, biz_type, order_no, user_id, amount, reason, status, "
                        + "created_at FROM pay_refund WHERE pay_no = ?", MAPPER, payNo);
        return list.stream().findFirst();
    }
}
