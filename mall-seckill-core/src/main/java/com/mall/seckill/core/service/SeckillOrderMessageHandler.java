package com.mall.seckill.core.service;

import com.mall.seckill.core.entity.SeckillOrder;
import com.mall.seckill.core.exception.PermanentMessageException;
import com.mall.seckill.core.exception.StockInconsistentException;
import com.mall.seckill.core.mq.SeckillOrderMessage;
import com.mall.seckill.core.redis.SeckillLuaExecutor;
import com.mall.seckill.core.redis.SeckillStateStore;
import com.mall.seckill.core.repository.SeckillOrderRepository;
import com.mall.seckill.core.state.SeckillStateStatus;
import com.mall.seckill.core.state.StateSnapshot;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.Optional;

/**
 * 消费者侧处理逻辑（方案 A）：
 * 1. 先看用户状态：SUCCESS/CANCELLED/FAILED 直接 ack；attempt 不匹配说明是旧消息，丢弃；
 * 2. PENDING 且 attempt 匹配：本地事务建单，成功后 CAS 置 SUCCESS；
 * 3. 确定不会建单的失败：CAS 置 FAILED 并回补 Redis；
 * 4. 其他异常抛出，交由 MQ 重试。
 */
@Service
public class SeckillOrderMessageHandler {

    private static final Logger log = LoggerFactory.getLogger(SeckillOrderMessageHandler.class);

    private final SeckillOrderRepository orderRepository;
    private final SeckillOrderTxService txService;
    private final SeckillLuaExecutor luaExecutor;
    private final SeckillStateStore stateStore;

    public SeckillOrderMessageHandler(SeckillOrderRepository orderRepository,
                                      SeckillOrderTxService txService,
                                      SeckillLuaExecutor luaExecutor,
                                      SeckillStateStore stateStore) {
        this.orderRepository = orderRepository;
        this.txService = txService;
        this.luaExecutor = luaExecutor;
        this.stateStore = stateStore;
    }

    public void handle(SeckillOrderMessage message) {
        Optional<StateSnapshot> stateOpt = stateStore.get(message.activityId(), message.skuId(),
                message.userId());
        if (stateOpt.isPresent()) {
            StateSnapshot state = stateOpt.get();
            if (state.status() != SeckillStateStatus.PENDING) {
                stateStore.zremPending(message.activityId(), message.skuId(), message.userId(),
                        message.attempt());
                return;
            }
            if (!message.attempt().equals(state.attempt())) {
                log.warn("stale seckill message dropped. msgAttempt={}, stateAttempt={}, activityId={}, skuId={}, userId={}",
                        message.attempt(), state.attempt(), message.activityId(), message.skuId(),
                        message.userId());
                stateStore.zremPending(message.activityId(), message.skuId(), message.userId(),
                        message.attempt());
                return;
            }
        }

        Optional<SeckillOrder> existing = orderRepository.findByActivitySkuUser(
                message.activityId(), message.skuId(), message.userId());
        if (existing.isPresent()) {
            boolean transitioned = luaExecutor.markSuccess(message.activityId(), message.skuId(),
                    message.userId(), message.attempt(), existing.get().orderNo());
            if (!transitioned) {
                log.warn("order already exists but state transition to SUCCESS failed. attempt={}, orderNo={}",
                        message.attempt(), existing.get().orderNo());
            }
            stateStore.zremPending(message.activityId(), message.skuId(), message.userId(),
                    message.attempt());
            return;
        }

        try {
            SeckillOrder order = txService.create(message);
            boolean transitioned = luaExecutor.markSuccess(message.activityId(), message.skuId(),
                    message.userId(), message.attempt(), order.orderNo());
            if (!transitioned) {
                log.error("order created but state transition to SUCCESS failed. attempt={}, orderNo={}",
                        message.attempt(), order.orderNo());
            }
            stateStore.zremPending(message.activityId(), message.skuId(), message.userId(),
                    message.attempt());
        } catch (StockInconsistentException e) {
            log.error("stock drift detected, marking state FAILED and restoring redis. message={}", message, e);
            boolean transitioned = luaExecutor.markFailed(message.activityId(), message.skuId(),
                    message.userId(), message.attempt());
            if (!transitioned) {
                log.error("state transition to FAILED skipped (state changed). attempt={}", message.attempt());
            }
            stateStore.zremPending(message.activityId(), message.skuId(), message.userId(),
                    message.attempt());
        } catch (PermanentMessageException e) {
            log.error("permanent message failure, marking state FAILED and restoring redis. message={}, reason={}",
                    message, e.getMessage());
            boolean transitioned = luaExecutor.markFailed(message.activityId(), message.skuId(),
                    message.userId(), message.attempt());
            if (!transitioned) {
                log.error("state transition to FAILED skipped (state changed). attempt={}", message.attempt());
            }
            stateStore.zremPending(message.activityId(), message.skuId(), message.userId(),
                    message.attempt());
        }
    }
}
