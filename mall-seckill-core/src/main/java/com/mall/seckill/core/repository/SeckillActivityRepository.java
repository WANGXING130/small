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
}
