package com.mall.seckill.core.service.base;

import com.mall.seckill.core.entity.SeckillAttempt;
import com.mall.seckill.core.repository.SeckillAttemptRepository;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.util.Optional;

/**
 * attempt 终态仲裁：
 * - 消费者事务插入 ORDERED；
 * - 消费者永久失败/恢复 Job 插入 FAILED；
 * - attempt_id 唯一键保证只有一方获胜。
 */
@Service
public class SeckillAttemptClaimService {

    public enum Status {
        ORDERED,
        FAILED,
        ALREADY_FAILED
    }

    public record ClaimResult(Status status, String orderNo) {
        public boolean ordered() {
            return status == Status.ORDERED;
        }
    }

    private final SeckillAttemptRepository attemptRepository;

    public SeckillAttemptClaimService(SeckillAttemptRepository attemptRepository) {
        this.attemptRepository = attemptRepository;
    }

    /**
     * 尝试把 attempt 抢占为 FAILED。
     * 如果已有 ORDERED，则说明消费者已经建单，调用方必须按成功处理。
     */
    public Optional<SeckillAttempt> find(String attemptId) {
        return attemptRepository.findByAttemptId(attemptId);
    }

    public ClaimResult claimFailed(String attemptId, long activityId, long skuId, long userId) {
        try {
            attemptRepository.insertFailed(attemptId, activityId, skuId, userId);
            return new ClaimResult(Status.FAILED, null);
        } catch (DuplicateKeyException e) {
            SeckillAttempt existing = attemptRepository.findByAttemptId(attemptId)
                    .orElseThrow(() -> new IllegalStateException(
                            "seckill attempt exists but cannot be loaded: " + attemptId));
            if (existing.status() == SeckillAttempt.STATUS_ORDERED) {
                return new ClaimResult(Status.ORDERED, existing.orderNo());
            }
            return new ClaimResult(Status.ALREADY_FAILED, null);
        }
    }

    /**
     * 必须在消费者建单事务内调用；重复键会让整个事务回滚。
     */
    public void claimOrdered(String attemptId, long activityId, long skuId, long userId,
                             String orderNo) {
        attemptRepository.insertOrdered(attemptId, activityId, skuId, userId, orderNo);
    }
}
