package com.mall.seckill.core.service.close;

import com.mall.close.api.CloseResult;
import com.mall.seckill.api.enums.OrderStatus;
import com.mall.seckill.core.entity.ExpiredOrder;
import com.mall.seckill.core.entity.SeckillOrder;
import com.mall.seckill.core.redis.RedisDistributedLock;
import com.mall.seckill.core.redis.SeckillKeyBuilder;
import com.mall.seckill.core.redis.SeckillLuaExecutor;
import com.mall.seckill.core.repository.SeckillOrderRepository;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 超时关单：与消费者共用同一把用户+SKU 锁，避免关单与 markSuccess 交叉。
 *
 * <p>DB 是订单状态的最终事实。DB CAS + 库存回补成功后，Redis 终态只做一次
 * best-effort 写入；失败只记录日志，由结果查询按 DB 事实兜底并顺手修复 Redis。</p>
 */
@Service
public class SeckillCancelService {

    private static final Logger log = LoggerFactory.getLogger(SeckillCancelService.class);
    private static final String STATE_WRITE_ERROR_METRIC = "seckill_cancel_state_write_error_total";

    private final SeckillOrderRepository orderRepository;
    private final SeckillCancelTxService cancelTxService;
    private final SeckillLuaExecutor luaExecutor;
    private final SeckillKeyBuilder keys;
    private final RedisDistributedLock lock;
    private final MeterRegistry meterRegistry;

    public SeckillCancelService(SeckillOrderRepository orderRepository,
                                SeckillCancelTxService cancelTxService,
                                SeckillLuaExecutor luaExecutor,
                                SeckillKeyBuilder keys,
                                RedisDistributedLock lock,
                                MeterRegistry meterRegistry) {
        this.orderRepository = orderRepository;
        this.cancelTxService = cancelTxService;
        this.luaExecutor = luaExecutor;
        this.keys = keys;
        this.lock = lock;
        this.meterRegistry = meterRegistry;
    }

    /**
     * 按单号关闭一笔秒杀订单，供延迟关单消费者使用。
     */
    public CloseResult cancelOne(String orderNo) {
        Optional<SeckillOrder> optional = orderRepository.findByOrderNo(orderNo);
        if (optional.isEmpty()) {
            return CloseResult.skipped();
        }
        SeckillOrder order = optional.get();
        if (order.status() != OrderStatus.PENDING_PAYMENT.getCode()) {
            return CloseResult.skipped();
        }
        LocalDateTime now = LocalDateTime.now();
        if (order.expireTime().isAfter(now)) {
            return CloseResult.notDue(Duration.between(now, order.expireTime()).getSeconds());
        }
        return cancelWithLock(toExpired(order));
    }

    /**
     * 延迟关单和批量兜底共用同一套锁 + DB CAS + Redis 终态逻辑。
     */
    private CloseResult cancelWithLock(ExpiredOrder order) {
        String lockKey = keys.lockKey(order.activityId(), order.skuId(), order.userId());
        String token = UUID.randomUUID().toString();
        if (!lock.tryLock(lockKey, token)) {
            return CloseResult.retry();
        }
        try {
            if (!cancelTxService.cancel(order)) {
                return CloseResult.skipped();
            }
            try {
                boolean ok = luaExecutor.markCancelled(order.activityId(), order.skuId(),
                        order.userId(), order.attemptId(), order.orderNo());
                if (!ok) {
                    log.warn("DB order cancelled but state is not SUCCESS/PENDING, skip Redis write. orderNo={}",
                            order.orderNo());
                }
            } catch (RuntimeException e) {
                // DB 已是最终事实；结果查询会按 DB 状态兜底并修复 Redis。
                // 保留一个轻量可告警信号，不做重试/补偿扫描。
                meterRegistry.counter(STATE_WRITE_ERROR_METRIC).increment();
                log.error("DB order cancelled but Redis terminal state write failed. orderNo={}",
                        order.orderNo(), e);
            }
            return CloseResult.closed();
        } finally {
            lock.unlock(lockKey, token);
        }
    }

    public int cancelExpired(int limit) {
        return cancelExpired(limit, 0);
    }

    /**
     * @param graceSeconds 只处理过期超过该时间的订单，给延迟消息留出处理窗口
     */
    public int cancelExpired(int limit, long graceSeconds) {
        LocalDateTime now = LocalDateTime.now().minusSeconds(Math.max(0, graceSeconds));
        List<ExpiredOrder> expired = orderRepository.findExpired(now, limit);
        int cancelled = 0;
        for (ExpiredOrder order : expired) {
            try {
                if (cancelWithLock(order).status() == CloseResult.Status.CLOSED) {
                    cancelled++;
                }
            } catch (RuntimeException e) {
                log.error("cancel expired order failed, will retry next round. order={}", order, e);
            }
        }
        return cancelled;
    }

    private static ExpiredOrder toExpired(SeckillOrder order) {
        return new ExpiredOrder(order.orderNo(), order.attemptId(), order.activityId(),
                order.skuId(), order.userId());
    }
}
