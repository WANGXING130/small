package com.mall.seckill.core.repository;

import com.mall.seckill.core.entity.SeckillAttempt;
import com.mall.seckill.core.repository.mapper.SeckillAttemptMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

/**
 * attempt 抢占表仓储：对外保留原 JdbcTemplate 仓储的 API，内部委托 MyBatis mapper。
 */
@Repository
@RequiredArgsConstructor
public class SeckillAttemptRepository {

    private final SeckillAttemptMapper mapper;

    /**
     * 必须在消费者建单事务内调用；重复键会让整个事务回滚。
     */
    public void insertOrdered(String attemptId, long activityId, long skuId, long userId,
                              String orderNo) {
        mapper.insertOrdered(attemptId, activityId, skuId, userId, orderNo);
    }

    /**
     * 恢复 Job/消费者失败路径抢占 FAILED；attempt_id 已存在时抛出 DuplicateKeyException。
     */
    public void insertFailed(String attemptId, long activityId, long skuId, long userId) {
        mapper.insertFailed(attemptId, activityId, skuId, userId);
    }

    public Optional<SeckillAttempt> findByAttemptId(String attemptId) {
        return Optional.ofNullable(mapper.findByAttemptId(attemptId));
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
        return mapper.findAttemptIdsByActivityEndBefore(cutoff, Math.max(1, limit));
    }

    /**
     * 清理前需要检查 state/pending 是否仍引用该 attempt，所以返回完整行。
     * created_at 边界用于排除手工插入/时钟异常产生的“晚到 attempt”。
     */
    public List<SeckillAttempt> findAttemptsByActivityEndBefore(LocalDateTime cutoff, int limit) {
        return mapper.findAttemptsByActivityEndBefore(cutoff, Math.max(1, limit));
    }

    /**
     * 兜底清理没有对应活动行的孤儿 attempt（正常不会出现，活动行被手工删除时才可能）。
     */
    public List<String> findOrphanAttemptIdsBefore(LocalDateTime cutoff, int limit) {
        return mapper.findOrphanAttemptIdsBefore(cutoff, Math.max(1, limit));
    }

    public List<SeckillAttempt> findOrphanAttemptsBefore(LocalDateTime cutoff, int limit) {
        return mapper.findOrphanAttemptsBefore(cutoff, Math.max(1, limit));
    }

    public int deleteByAttemptIds(List<String> attemptIds) {
        if (attemptIds == null || attemptIds.isEmpty()) {
            return 0;
        }
        return mapper.deleteByAttemptIds(attemptIds);
    }

    /**
     * 保留给孤儿/手工维护场景；主清理链路使用 activity-based 查询。
     */
    public int deleteOlderThan(LocalDateTime cutoff, int limit) {
        return mapper.deleteOlderThan(cutoff, Math.max(1, limit));
    }

    /**
     * 不只检查表存在，还检查实际用到的列，能发现半迁移/缺列。
     */
    public boolean schemaReady() {
        try {
            mapper.schemaProbe();
            return true;
        } catch (DataAccessException e) {
            return false;
        }
    }
}
