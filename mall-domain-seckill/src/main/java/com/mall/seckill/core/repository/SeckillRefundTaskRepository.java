package com.mall.seckill.core.repository;

import com.mall.seckill.core.entity.SeckillRefundTask;
import com.mall.seckill.core.repository.mapper.SeckillRefundTaskMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 秒杀退款终态修复任务仓储：保持仓储 API 不变，内部委托 MyBatis mapper。
 */
@Repository
@RequiredArgsConstructor
public class SeckillRefundTaskRepository {

    private static final int MAX_ERROR_LENGTH = 240;

    private final SeckillRefundTaskMapper mapper;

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
        mapper.insert(refundNo, orderNo, attemptId, activityId, skuId, userId);
    }

    public int insertIgnore(String refundNo, String orderNo, String attemptId, long activityId,
                            long skuId, long userId) {
        return mapper.insertIgnore(refundNo, orderNo, attemptId, activityId, skuId, userId);
    }

    public Optional<SeckillRefundTask> findByRefundNo(String refundNo) {
        return Optional.ofNullable(mapper.findByRefundNo(refundNo));
    }

    public List<SeckillRefundTask> findProcessing(int limit) {
        return mapper.findProcessing(limit);
    }

    /**
     * 只捞取 Redis/锁等瞬时原因的死信；永久状态不匹配留给人工处理。
     */
    public List<SeckillRefundTask> findDeadRetryable(int limit) {
        return mapper.findDeadRetryable(limit);
    }

    public int markSuccess(String refundNo) {
        return mapper.markSuccess(refundNo);
    }

    public int incrementAttempt(String refundNo, LocalDateTime nextRetryAt, String error) {
        return mapper.incrementAttempt(refundNo, nextRetryAt, truncateError(error));
    }

    public int markFailed(String refundNo, String error) {
        return mapper.markFailed(refundNo, truncateError(error));
    }

    /**
     * 更新死信原因：永久原因写成 DEAD_PERMANENT:...，让 findDeadRetryable 不再选中。
     */
    public int markDeadReason(String refundNo, String error) {
        return mapper.markDeadReason(refundNo, truncateError(error));
    }
}
