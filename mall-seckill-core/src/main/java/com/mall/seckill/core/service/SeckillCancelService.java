package com.mall.seckill.core.service;

import com.mall.seckill.core.entity.ExpiredOrder;
import com.mall.seckill.core.redis.SeckillLuaExecutor;
import com.mall.seckill.core.redis.SeckillStateStore;
import com.mall.seckill.core.repository.SeckillOrderRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 超时关单任务：DB 事务完成后，再回滚 Redis 状态与库存（允许短暂最终一致）。
 */
@Service
public class SeckillCancelService {

    private static final Logger log = LoggerFactory.getLogger(SeckillCancelService.class);

    private final SeckillOrderRepository orderRepository;
    private final SeckillCancelTxService cancelTxService;
    private final SeckillLuaExecutor luaExecutor;
    private final SeckillStateStore stateStore;

    public SeckillCancelService(SeckillOrderRepository orderRepository,
                                SeckillCancelTxService cancelTxService,
                                SeckillLuaExecutor luaExecutor,
                                SeckillStateStore stateStore) {
        this.orderRepository = orderRepository;
        this.cancelTxService = cancelTxService;
        this.luaExecutor = luaExecutor;
        this.stateStore = stateStore;
    }

    public int cancelExpired(int limit) {
        List<ExpiredOrder> expired = orderRepository.findExpired(LocalDateTime.now(), limit);
        int cancelled = 0;
        for (ExpiredOrder order : expired) {
            try {
                if (!cancelTxService.cancel(order)) {
                    continue;
                }
                boolean transitioned = luaExecutor.markCancelled(order.activityId(), order.skuId(),
                        order.userId(), order.attemptId(), order.orderNo());
                if (!transitioned) {
                    log.error("DB order cancelled but Redis state transition failed. orderNo={}, attempt={}",
                            order.orderNo(), order.attemptId());
                }
                stateStore.zremPending(order.activityId(), order.skuId(), order.userId(),
                        order.attemptId());
                cancelled++;
            } catch (RuntimeException e) {
                log.error("cancel expired order failed, will retry next round. order={}", order, e);
            }
        }
        return cancelled;
    }
}
