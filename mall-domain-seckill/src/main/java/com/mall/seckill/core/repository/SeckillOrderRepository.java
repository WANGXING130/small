package com.mall.seckill.core.repository;

import com.mall.seckill.core.entity.ExpiredOrder;
import com.mall.seckill.core.entity.SeckillOrder;
import com.mall.seckill.core.repository.mapper.SeckillOrderMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 秒杀订单仓储：对外保留原 JdbcTemplate 仓储的 API，内部委托 MyBatis mapper。
 */
@Repository
@RequiredArgsConstructor
public class SeckillOrderRepository {

    private final SeckillOrderMapper mapper;

    public void insert(String orderNo, String attemptId, long activityId, long skuId, long userId,
                       int quantity, BigDecimal seckillPrice, BigDecimal payAmount,
                       LocalDateTime expireTime) {
        mapper.insert(orderNo, attemptId, activityId, skuId, userId, quantity, seckillPrice,
                payAmount, expireTime);
    }

    public Optional<SeckillOrder> findByOrderNo(String orderNo) {
        return Optional.ofNullable(mapper.findByOrderNo(orderNo));
    }

    public Optional<SeckillOrder> findByAttemptId(String attemptId) {
        return Optional.ofNullable(mapper.findByAttemptId(attemptId));
    }

    /**
     * 仅查询活动中的订单（待支付/已支付）；已取消/已退款不占用购买资格。
     */
    public Optional<SeckillOrder> findByActivitySkuUser(long activityId, long skuId, long userId) {
        return Optional.ofNullable(mapper.findByActivitySkuUser(activityId, skuId, userId));
    }

    /**
     * 结果查询兜底：包含历史取消/退款订单。
     */
    public Optional<SeckillOrder> findLatestByActivitySkuUser(long activityId, long skuId,
                                                              long userId) {
        return Optional.ofNullable(mapper.findLatestByActivitySkuUser(activityId, skuId, userId));
    }

    public List<ExpiredOrder> findExpired(LocalDateTime now, int limit) {
        return mapper.findExpired(now, limit);
    }

    public int cancel(String orderNo, String reason) {
        return mapper.cancel(orderNo, reason);
    }

    public int markPaid(String orderNo) {
        return mapper.markPaid(orderNo);
    }

    public int markRefunded(String orderNo) {
        return mapper.markRefunded(orderNo);
    }

    /**
     * 活动下是否仍有未支付订单，用于库存回收前在锁内做最终确认。
     */
    public boolean existsUnpaidByActivity(long activityId) {
        return mapper.countUnpaidByActivity(activityId) > 0;
    }

    public long countByActivity(long activityId) {
        Long count = mapper.countByActivity(activityId);
        return count == null ? 0L : count;
    }
}
