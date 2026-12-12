package com.mall.seckill.core.repository;

import com.mall.seckill.core.entity.SeckillAttempt;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

@Repository
public class SeckillAttemptRepository {

    private static final RowMapper<SeckillAttempt> MAPPER = (rs, rowNum) -> {
        Timestamp createdAt = rs.getTimestamp("created_at");
        return new SeckillAttempt(
                rs.getString("attempt_id"),
                rs.getLong("activity_id"),
                rs.getLong("sku_id"),
                rs.getLong("user_id"),
                rs.getInt("status"),
                rs.getString("order_no"),
                createdAt == null ? null : createdAt.toLocalDateTime());
    };

    private final JdbcTemplate jdbc;

    public SeckillAttemptRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * 必须在消费者建单事务内调用；重复键会让整个事务回滚。
     */
    public void insertOrdered(String attemptId, long activityId, long skuId, long userId,
                              String orderNo) {
        jdbc.update("INSERT INTO seckill_attempt(attempt_id, activity_id, sku_id, user_id, "
                        + "status, order_no) VALUES (?, ?, ?, ?, ?, ?)",
                attemptId, activityId, skuId, userId, SeckillAttempt.STATUS_ORDERED, orderNo);
    }

    /**
     * 恢复 Job/消费者失败路径抢占 FAILED；attempt_id 已存在时抛出 DuplicateKeyException。
     */
    public void insertFailed(String attemptId, long activityId, long skuId, long userId) {
        jdbc.update("INSERT INTO seckill_attempt(attempt_id, activity_id, sku_id, user_id, status) "
                        + "VALUES (?, ?, ?, ?, ?)",
                attemptId, activityId, skuId, userId, SeckillAttempt.STATUS_FAILED);
    }

    public Optional<SeckillAttempt> findByAttemptId(String attemptId) {
        List<SeckillAttempt> list = jdbc.query(
                "SELECT * FROM seckill_attempt WHERE attempt_id = ?", MAPPER, attemptId);
        return list.stream().findFirst();
    }

    /**
     * 按活动结束时间找到可以清理的 attempt。
     * state TTL 最晚是 activity.end_time + state.retentionHours，
     * 所以 end_time < now - stateRetention 时 attempt 已不再被 state/pending 引用。
     *
     * <p>额外要求 created_at < cutoff：正常 attempt 一定创建于活动窗口内，
     * 该条件不会漏删；但能防止手工插入/时钟异常产生的“晚到 attempt”在
     * state 仍存活时被清掉。</p>
     */
    public List<String> findAttemptIdsByActivityEndBefore(LocalDateTime cutoff, int limit) {
        Timestamp cutoffTimestamp = Timestamp.valueOf(cutoff);
        return jdbc.queryForList(
                "SELECT a.attempt_id FROM seckill_attempt a "
                        + "JOIN seckill_activity act ON act.id = a.activity_id "
                        + "WHERE act.end_time < ? AND a.created_at < ? "
                        + "ORDER BY a.created_at, a.attempt_id LIMIT ?",
                String.class, cutoffTimestamp, cutoffTimestamp, Math.max(1, limit));
    }

    /**
     * 清理前需要检查 state/pending 是否仍引用该 attempt，所以返回完整行。
     * created_at 边界用于排除手工插入/时钟异常产生的“晚到 attempt”。
     */
    public List<SeckillAttempt> findAttemptsByActivityEndBefore(LocalDateTime cutoff, int limit) {
        Timestamp cutoffTimestamp = Timestamp.valueOf(cutoff);
        return jdbc.query(
                "SELECT a.* FROM seckill_attempt a "
                        + "JOIN seckill_activity act ON act.id = a.activity_id "
                        + "WHERE act.end_time < ? AND a.created_at < ? "
                        + "ORDER BY a.created_at, a.attempt_id LIMIT ?",
                MAPPER, cutoffTimestamp, cutoffTimestamp, Math.max(1, limit));
    }

    /**
     * 兜底清理没有对应活动行的孤儿 attempt（正常不会出现，活动行被手工删除时才可能）。
     */
    public List<String> findOrphanAttemptIdsBefore(LocalDateTime cutoff, int limit) {
        return jdbc.queryForList(
                "SELECT a.attempt_id FROM seckill_attempt a "
                        + "LEFT JOIN seckill_activity act ON act.id = a.activity_id "
                        + "WHERE act.id IS NULL AND a.created_at < ? "
                        + "ORDER BY a.created_at, a.attempt_id LIMIT ?",
                String.class, Timestamp.valueOf(cutoff), Math.max(1, limit));
    }

    public List<SeckillAttempt> findOrphanAttemptsBefore(LocalDateTime cutoff, int limit) {
        return jdbc.query(
                "SELECT a.* FROM seckill_attempt a "
                        + "LEFT JOIN seckill_activity act ON act.id = a.activity_id "
                        + "WHERE act.id IS NULL AND a.created_at < ? "
                        + "ORDER BY a.created_at, a.attempt_id LIMIT ?",
                MAPPER, Timestamp.valueOf(cutoff), Math.max(1, limit));
    }

    public int deleteByAttemptIds(List<String> attemptIds) {
        if (attemptIds == null || attemptIds.isEmpty()) {
            return 0;
        }
        String placeholders = String.join(",", Collections.nCopies(attemptIds.size(), "?"));
        return jdbc.update("DELETE FROM seckill_attempt WHERE attempt_id IN (" + placeholders + ")",
                attemptIds.toArray());
    }

    /**
     * 保留给孤儿/手工维护场景；主清理链路使用 activity-based 查询。
     */
    public int deleteOlderThan(java.time.LocalDateTime cutoff, int limit) {
        return jdbc.update("DELETE FROM seckill_attempt WHERE created_at < ? "
                        + "ORDER BY created_at, attempt_id LIMIT ?",
                java.sql.Timestamp.valueOf(cutoff), Math.max(1, limit));
    }

    /**
     * 不只检查表存在，还检查实际用到的列，能发现半迁移/缺列。
     */
    public boolean schemaReady() {
        try {
            jdbc.queryForList("SELECT attempt_id, activity_id, sku_id, user_id, status, order_no, "
                    + "created_at FROM seckill_attempt LIMIT 1");
            return true;
        } catch (org.springframework.dao.DataAccessException e) {
            return false;
        }
    }
}
