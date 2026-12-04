package com.mall.seckill.core.repository;

import com.mall.seckill.core.entity.ExpiredOrder;
import com.mall.seckill.core.entity.SeckillOrder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public class SeckillOrderRepository {

    private static final RowMapper<SeckillOrder> ORDER_MAPPER = (rs, rowNum) -> new SeckillOrder(
            rs.getLong("id"),
            rs.getString("order_no"),
            rs.getString("attempt_id"),
            rs.getLong("activity_id"),
            rs.getLong("sku_id"),
            rs.getLong("user_id"),
            rs.getInt("quantity"),
            rs.getBigDecimal("seckill_price"),
            rs.getBigDecimal("pay_amount"),
            rs.getInt("status"),
            rs.getTimestamp("expire_time").toLocalDateTime());

    private static final RowMapper<ExpiredOrder> EXPIRED_MAPPER = (rs, rowNum) -> new ExpiredOrder(
            rs.getString("order_no"),
            rs.getString("attempt_id"),
            rs.getLong("activity_id"),
            rs.getLong("sku_id"),
            rs.getLong("user_id"));

    private final JdbcTemplate jdbc;

    public SeckillOrderRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(String orderNo, String attemptId, long activityId, long skuId, long userId,
                       int quantity, BigDecimal seckillPrice, BigDecimal payAmount,
                       LocalDateTime expireTime) {
        jdbc.update("INSERT INTO seckill_order(order_no, attempt_id, activity_id, sku_id, user_id, "
                        + "quantity, seckill_price, pay_amount, status, expire_time) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, 0, ?)",
                orderNo, attemptId, activityId, skuId, userId, quantity, seckillPrice, payAmount,
                Timestamp.valueOf(expireTime));
    }

    public Optional<SeckillOrder> findByOrderNo(String orderNo) {
        List<SeckillOrder> list = jdbc.query(
                "SELECT * FROM seckill_order WHERE order_no = ?", ORDER_MAPPER, orderNo);
        return list.stream().findFirst();
    }

    public Optional<SeckillOrder> findByAttemptId(String attemptId) {
        List<SeckillOrder> list = jdbc.query(
                "SELECT * FROM seckill_order WHERE attempt_id = ?", ORDER_MAPPER, attemptId);
        return list.stream().findFirst();
    }

    /**
     * 仅查询活动中的订单（待支付/已支付）；已取消/已退款不占用购买资格。
     */
    public Optional<SeckillOrder> findByActivitySkuUser(long activityId, long skuId, long userId) {
        List<SeckillOrder> list = jdbc.query(
                "SELECT * FROM seckill_order WHERE activity_id = ? AND sku_id = ? AND user_id = ? "
                        + "AND status IN (0, 1) ORDER BY id DESC LIMIT 1",
                ORDER_MAPPER, activityId, skuId, userId);
        return list.stream().findFirst();
    }

    /**
     * 结果查询兜底：包含历史取消/退款订单。
     */
    public Optional<SeckillOrder> findLatestByActivitySkuUser(long activityId, long skuId, long userId) {
        List<SeckillOrder> list = jdbc.query(
                "SELECT * FROM seckill_order WHERE activity_id = ? AND sku_id = ? AND user_id = ? "
                        + "ORDER BY id DESC LIMIT 1",
                ORDER_MAPPER, activityId, skuId, userId);
        return list.stream().findFirst();
    }

    public List<ExpiredOrder> findExpired(LocalDateTime now, int limit) {
        return jdbc.query(
                "SELECT order_no, attempt_id, activity_id, sku_id, user_id FROM seckill_order "
                        + "WHERE status = 0 AND expire_time <= ? ORDER BY expire_time LIMIT ?",
                EXPIRED_MAPPER, Timestamp.valueOf(now), limit);
    }

    public int cancel(String orderNo, String reason) {
        return jdbc.update("UPDATE seckill_order SET status = 2, cancel_time = NOW(3), cancel_reason = ? "
                + "WHERE order_no = ? AND status = 0", reason, orderNo);
    }

    public int markPaid(String orderNo) {
        return jdbc.update("UPDATE seckill_order SET status = 1, pay_time = NOW(3) "
                + "WHERE order_no = ? AND status = 0", orderNo);
    }

    public int markRefunded(String orderNo) {
        return jdbc.update("UPDATE seckill_order SET status = 3 WHERE order_no = ? AND status = 1", orderNo);
    }

    /**
     * 活动下是否仍有未支付订单，用于库存回收前在锁内做最终确认。
     */
    public boolean existsUnpaidByActivity(long activityId) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM seckill_order WHERE activity_id = ? AND status = 0",
                Integer.class, activityId);
        return count != null && count > 0;
    }

    public long countByActivity(long activityId) {
        Long count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM seckill_order WHERE activity_id = ?", Long.class, activityId);
        return count == null ? 0L : count;
    }
}
