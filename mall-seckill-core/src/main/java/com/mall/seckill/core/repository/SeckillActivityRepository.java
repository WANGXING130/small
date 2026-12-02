package com.mall.seckill.core.repository;

import com.mall.seckill.core.entity.SeckillActivity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public class SeckillActivityRepository {

    private static final String COLUMNS =
            "id, name, start_time, end_time, status, preheat_status, pay_timeout_sec, release_quota_on_cancel";

    private static final RowMapper<SeckillActivity> MAPPER = (rs, rowNum) -> new SeckillActivity(
            rs.getLong("id"),
            rs.getString("name"),
            rs.getTimestamp("start_time").toLocalDateTime(),
            rs.getTimestamp("end_time").toLocalDateTime(),
            rs.getInt("status"),
            rs.getInt("preheat_status"),
            rs.getInt("pay_timeout_sec"),
            rs.getInt("release_quota_on_cancel") == 1);

    private final JdbcTemplate jdbc;

    public SeckillActivityRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public long insert(String name, LocalDateTime startTime, LocalDateTime endTime,
                       int payTimeoutSeconds, boolean releaseQuotaOnCancel) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(
                    "INSERT INTO seckill_activity(name, start_time, end_time, status, preheat_status, "
                            + "pay_timeout_sec, release_quota_on_cancel) VALUES (?, ?, ?, 1, 0, ?, ?)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, name);
            ps.setTimestamp(2, Timestamp.valueOf(startTime));
            ps.setTimestamp(3, Timestamp.valueOf(endTime));
            ps.setInt(4, payTimeoutSeconds);
            ps.setInt(5, releaseQuotaOnCancel ? 1 : 0);
            return ps;
        }, keyHolder);
        Number key = keyHolder.getKey();
        if (key == null) {
            throw new IllegalStateException("failed to generate activity id");
        }
        return key.longValue();
    }

    public Optional<SeckillActivity> findById(long id) {
        List<SeckillActivity> list = jdbc.query(
                "SELECT " + COLUMNS + " FROM seckill_activity WHERE id = ?", MAPPER, id);
        return list.stream().findFirst();
    }

    public int updatePreheatStatus(long id, int preheatStatus) {
        return jdbc.update("UPDATE seckill_activity SET preheat_status = ? WHERE id = ?", preheatStatus, id);
    }

    /**
     * 活动结束后仍保留一天，用于清理可能残留的 pending 请求。
     */
    public List<SeckillActivity> findCompensatable(LocalDateTime now) {
        return jdbc.query(
                "SELECT " + COLUMNS + " FROM seckill_activity "
                        + "WHERE preheat_status = 2 AND end_time > ? ORDER BY id",
                MAPPER, Timestamp.valueOf(now.minusDays(1)));
    }

    /**
     * 已结束且存在普通库存划拨记录、尚未回收的活动。
     */
    public List<Long> findRecyclable(LocalDateTime cutoff, int limit) {
        return jdbc.queryForList(
                "SELECT DISTINCT a.id FROM seckill_activity a "
                        + "JOIN stock_allocation sa ON sa.activity_id = a.id AND sa.direction = 1 "
                        + "WHERE a.end_time <= ? AND a.stock_recycled = 0 AND a.status <> 4 "
                        // 仍有未支付订单时不回收，避免关单回补到已清零的秒杀库存
                        + "AND NOT EXISTS (SELECT 1 FROM seckill_order o "
                        + "                WHERE o.activity_id = a.id AND o.status = 0) "
                        + "ORDER BY a.id LIMIT ?",
                Long.class, Timestamp.valueOf(cutoff), limit);
    }

    public int markRecycled(long activityId) {
        return jdbc.update("UPDATE seckill_activity SET stock_recycled = 1, status = 3, "
                + "recycled_at = NOW(3) WHERE id = ? AND stock_recycled = 0", activityId);
    }

    /**
     * 主动取消活动并标记库存已释放，仅允许待开始/进行中的活动。
     */
    public int markCancelled(long activityId) {
        return jdbc.update("UPDATE seckill_activity SET status = 4, stock_recycled = 1, "
                + "recycled_at = NOW(3) WHERE id = ? AND stock_recycled = 0 "
                + "AND status IN (0, 1, 2)", activityId);
    }
}
