package com.mall.seckill.core.service;

import com.mall.close.service.CloseResult;
import com.mall.seckill.api.enums.OrderStatus;
import com.mall.seckill.core.entity.ExpiredOrder;
import com.mall.seckill.core.entity.SeckillOrder;
import com.mall.seckill.core.redis.RedisDistributedLock;
import com.mall.seckill.core.redis.SeckillKeyBuilder;
import com.mall.seckill.core.redis.SeckillLuaExecutor;
import com.mall.seckill.core.repository.SeckillOrderRepository;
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
 */
@Service
public class SeckillCancelService {

    private static final Logger log = LoggerFactory.getLogger(SeckillCancelService.class);

    private final SeckillOrderRepository orderRepository;
    private final SeckillCancelTxService cancelTxService;
    private final SeckillLuaExecutor luaExecutor;
    private final SeckillKeyBuilder keys;
    private final RedisDistributedLock lock;

    public SeckillCancelService(SeckillOrderRepository orderRepository,
                                SeckillCancelTxService cancelTxService,
                                SeckillLuaExecutor luaExecutor,
                                SeckillKeyBuilder keys,
                                RedisDistributedLock lock) {
        this.orderRepository = orderRepository;
        this.cancelTxService = cancelTxService;
        this.luaExecutor = luaExecutor;
        this.keys = keys;
        this.lock = lock;
    }

    /**
     * 按单号关闭一笔秒杀订单，供延迟关单消费者使用。
     */
    public CloseResult cancelOne(String orderNo) {
        Optional<SeckillOrder> optional = orderRepository.findByOrderNo(orderNo);
        if (optional.isEmpty()
                || optional.get().status() != OrderStatus.PENDING_PAYMENT.getCode()) {
            return CloseResult.skipped();
        }
        SeckillOrder order = optional.get();
        LocalDateTime now = LocalDateTime.now();
        if (order.expireTime().isAfter(now)) {
            return CloseResult.notDue(Duration.between(now, order.expireTime()).getSeconds());
        }

        String lockKey = keys.lockKey(order.activityId(), order.skuId(), order.userId());
        String token = UUID.randomUUID().toString();
        if (!lock.tryLock(lockKey, token)) {
            return CloseResult.retry();
        }
        try {
            ExpiredOrder expired = new ExpiredOrder(order.orderNo(), order.attemptId(),
                    order.activityId(), order.skuId(), order.userId());
            if (!cancelTxService.cancel(expired)) {
                return CloseResult.skipped();
            }
            boolean ok = luaExecutor.markCancelled(order.activityId(), order.skuId(),
                    order.userId(), order.attemptId(), order.orderNo());
            if (!ok) {
                log.warn("DB order cancelled but state is not SUCCESS/PENDING, skip Redis write. orderNo={}",
                        order.orderNo());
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
            String lockKey = keys.lockKey(order.activityId(), order.skuId(), order.userId());
            String token = UUID.randomUUID().toString();
            if (!lock.tryLock(lockKey, token)) {
                continue;
            }
            try {
                if (!cancelTxService.cancel(order)) {
                    continue;
                }
                boolean ok = luaExecutor.markCancelled(order.activityId(), order.skuId(),
                        order.userId(), order.attemptId(), order.orderNo());
                if (!ok) {
                    log.warn("DB order cancelled but state is not SUCCESS/PENDING, skip Redis write. orderNo={}",
                            order.orderNo());
                }
                cancelled++;
            } catch (RuntimeException e) {
                log.error("cancel expired order failed, will retry next round. order={}", order, e);
            } finally {
                lock.unlock(lockKey, token);
            }
        }
        return cancelled;
    }
}
