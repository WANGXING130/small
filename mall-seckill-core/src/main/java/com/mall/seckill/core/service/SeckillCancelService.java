package com.mall.seckill.core.service;

import com.mall.seckill.core.entity.ExpiredOrder;
import com.mall.seckill.core.redis.RedisDistributedLock;
import com.mall.seckill.core.redis.SeckillKeyBuilder;
import com.mall.seckill.core.redis.SeckillLuaExecutor;
import com.mall.seckill.core.repository.SeckillOrderRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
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

    public int cancelExpired(int limit) {
        List<ExpiredOrder> expired = orderRepository.findExpired(LocalDateTime.now(), limit);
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
