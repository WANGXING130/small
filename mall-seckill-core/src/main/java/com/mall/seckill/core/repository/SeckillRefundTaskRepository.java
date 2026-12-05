package com.mall.seckill.core.repository;

import com.mall.seckill.core.entity.SeckillRefundTask;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public class SeckillRefundTaskRepository {

    private static final RowMapper<SeckillRefundTask> MAPPER = (rs, rowNum) -> {
        Timestamp nextRetryAt = rs.getTimestamp("next_retry_at");
        Timestamp createdAt = rs.getTimestamp("created_at");
        return new SeckillRefundTask(
                rs.getLong("id"),
                rs.getString("refund_no"),
                rs.getString("order_no"),
                rs.getString("attempt_id"),
                rs.getLong("activity_id"),
                rs.getLong("sku_id"),
                rs.getLong("user_id"),
                rs.getInt("status"),
                rs.getInt("attempt_count"),
                nextRetryAt == null ? null : nextRetryAt.toLocalDateTime(),
                rs.getString("last_error"),
                createdAt == null ? null : createdAt.toLocalDateTime());
    };

    private static final int MAX_ERROR_LENGTH = 240;

    private final JdbcTemplate jdbc;

    public SeckillRefundTaskRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * last_error 列为 VARCHAR(255)，统一在仓库层截断，避免 Redis 异常消息过长导致更新失败。
     */
    static String truncateError(String error) {
        if (error == null) {
            return null;
        }
        return error.length() <= MAX_ERROR_LENGTH ? error : error.substring(0, MAX_ERROR_LENGTH);
    }

    public void insert(String refundNo, String orderNo, String attemptId, long activityId,
                       long skuId, long userId) {
        jdbc.update("INSERT INTO seckill_refund_task(refund_no, order_no, attempt_id, activity_id, "
                        + "sku_id, user_id, status) VALUES (?, ?, ?, ?, ?, ?, 0)",
                refundNo, orderNo, attemptId, activityId, skuId, userId);
    }

    public Optional<SeckillRefundTask> findByRefundNo(String refundNo) {
        List<SeckillRefundTask> list = jdbc.query(
                "SELECT * FROM seckill_refund_task WHERE refund_no = ?", MAPPER, refundNo);
        return list.stream().findFirst();
    }

    public List<SeckillRefundTask> findProcessing(int limit) {
        return jdbc.query("SELECT * FROM seckill_refund_task WHERE status = 0 "
                        + "AND (next_retry_at IS NULL OR next_retry_at <= NOW(3)) "
                        + "ORDER BY id LIMIT ?",
                MAPPER, limit);
    }

    /**
     * 只捞取 Redis/锁等瞬时原因的死信；永久状态不匹配留给人工处理。
     */
    public List<SeckillRefundTask> findDeadRetryable(int limit) {
        return jdbc.query("SELECT * FROM seckill_refund_task WHERE status = 2 "
                        + "AND (last_error LIKE 'REDIS_ERROR%' OR last_error = 'LOCK_BUSY') "
                        + "ORDER BY id LIMIT ?",
                MAPPER, limit);
    }

    public int markSuccess(String refundNo) {
        return jdbc.update("UPDATE seckill_refund_task SET status = 1, next_retry_at = NULL, "
                + "last_error = NULL WHERE refund_no = ? AND status IN (0, 2)", refundNo);
    }

    public int incrementAttempt(String refundNo, LocalDateTime nextRetryAt, String error) {
        return jdbc.update("UPDATE seckill_refund_task SET attempt_count = attempt_count + 1, "
                        + "next_retry_at = ?, last_error = ? WHERE refund_no = ? AND status = 0",
                Timestamp.valueOf(nextRetryAt), truncateError(error), refundNo);
    }

    public int markFailed(String refundNo, String error) {
        return jdbc.update("UPDATE seckill_refund_task SET status = 2, next_retry_at = NULL, "
                + "last_error = ? WHERE refund_no = ? AND status = 0", truncateError(error), refundNo);
    }

    /**
     * 更新死信原因：永久原因写成 DEAD_PERMANENT:...，让 findDeadRetryable 不再选中。
     */
    public int markDeadReason(String refundNo, String error) {
        return jdbc.update("UPDATE seckill_refund_task SET last_error = ? "
                + "WHERE refund_no = ? AND status = 2", truncateError(error), refundNo);
    }
}
