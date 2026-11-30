package com.mall.seckill.core.service;

import com.mall.seckill.core.entity.SeckillOrder;
import com.mall.seckill.core.exception.PermanentMessageException;
import com.mall.seckill.core.exception.SeckillLockBusyException;
import com.mall.seckill.core.exception.StockInconsistentException;
import com.mall.seckill.core.mq.SeckillOrderMessage;
import com.mall.seckill.core.redis.RedisDistributedLock;
import com.mall.seckill.core.redis.SeckillKeyBuilder;
import com.mall.seckill.core.redis.SeckillLuaExecutor;
import com.mall.seckill.core.redis.SeckillStateStore;
import com.mall.seckill.core.repository.SeckillOrderRepository;
import com.mall.seckill.core.state.SeckillStateStatus;
import com.mall.seckill.core.state.StateSnapshot;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.util.Optional;
import java.util.UUID;

/**
 * 消费者侧处理逻辑（方案 A + 用户级锁）：
 * 1. processed Set / state 预检；
 * 2. 按 (activityId, skuId, userId) 加 Redis 锁；
 * 3. 锁内 DCL 复检；
 * 4. DB 本地事务建单；
 * 5. 成功/永久失败后写 state + processed Set；
 * 6. 库存冲突或唯一键冲突先回查 active 订单，避免把“输掉仲裁”误置为 Failed。
 */
@Service
public class SeckillOrderMessageHandler {

    private static final Logger log = LoggerFactory.getLogger(SeckillOrderMessageHandler.class);

    private final SeckillOrderRepository orderRepository;
    private final SeckillOrderTxService txService;
    private final SeckillLuaExecutor luaExecutor;
    private final SeckillStateStore stateStore;
    private final SeckillKeyBuilder keys;
    private final RedisDistributedLock lock;

    public SeckillOrderMessageHandler(SeckillOrderRepository orderRepository,
                                      SeckillOrderTxService txService,
                                      SeckillLuaExecutor luaExecutor,
                                      SeckillStateStore stateStore,
                                      SeckillKeyBuilder keys,
                                      RedisDistributedLock lock) {
        this.orderRepository = orderRepository;
        this.txService = txService;
        this.luaExecutor = luaExecutor;
        this.stateStore = stateStore;
        this.keys = keys;
        this.lock = lock;
    }

    public void handle(SeckillOrderMessage message) {
        // 快速路径：已进入终态的 attempt 直接丢弃
        if (stateStore.isProcessed(message.activityId(), message.skuId(), message.attempt())) {
            stateStore.zremPending(message.activityId(), message.skuId(), message.userId(),
                    message.attempt());
            return;
        }
        if (isTerminalOrStale(message)) {
            stateStore.zremPending(message.activityId(), message.skuId(), message.userId(),
                    message.attempt());
            return;
        }

        String lockKey = keys.lockKey(message.activityId(), message.skuId(), message.userId());
        String token = UUID.randomUUID().toString();
        if (!lock.tryLock(lockKey, token)) {
            throw new SeckillLockBusyException("seckill lock busy: " + lockKey);
        }

        try {
            // 锁内 DCL：重复消息/旧消息在这里被挡住
            if (stateStore.isProcessed(message.activityId(), message.skuId(), message.attempt())) {
                stateStore.zremPending(message.activityId(), message.skuId(), message.userId(),
                        message.attempt());
                return;
            }
            if (isTerminalOrStale(message)) {
                stateStore.zremPending(message.activityId(), message.skuId(), message.userId(),
                        message.attempt());
                return;
            }

            Optional<SeckillOrder> existing = orderRepository.findByActivitySkuUser(
                    message.activityId(), message.skuId(), message.userId());
            if (existing.isPresent()) {
                transitionSuccess(message, existing.get().orderNo());
                return;
            }

            try {
                SeckillOrder order = txService.create(message);
                transitionSuccess(message, order.orderNo());
            } catch (StockInconsistentException e) {
                // 可能是另一条重复消息已经建单，本事务只是输掉库存行锁
                Optional<SeckillOrder> winner = orderRepository.findByActivitySkuUser(
                        message.activityId(), message.skuId(), message.userId());
                if (winner.isPresent()) {
                    log.warn("stock conflict but active order exists, treat as SUCCESS. attempt={}, orderNo={}",
                            message.attempt(), winner.get().orderNo());
                    transitionSuccess(message, winner.get().orderNo());
                } else {
                    log.error("stock drift detected, marking FAILED. message={}", message, e);
                    transitionFailure(message);
                }
            } catch (DuplicateKeyException e) {
                Optional<SeckillOrder> winner = orderRepository.findByActivitySkuUser(
                        message.activityId(), message.skuId(), message.userId());
                if (winner.isPresent()) {
                    log.warn("duplicate order conflict, treat as SUCCESS. attempt={}, orderNo={}",
                            message.attempt(), winner.get().orderNo());
                    transitionSuccess(message, winner.get().orderNo());
                } else {
                    log.error("duplicate key but no active order, retry later. message={}", message, e);
                    throw e;
                }
            } catch (PermanentMessageException e) {
                log.error("permanent message failure, marking FAILED. message={}, reason={}",
                        message, e.getMessage());
                transitionFailure(message);
            }
        } finally {
            lock.unlock(lockKey, token);
        }
    }

    /**
     * 只允许 PENDING 且 attempt 匹配的消息继续；终态或旧 attempt 返回 true。
     */
    private boolean isTerminalOrStale(SeckillOrderMessage message) {
        Optional<StateSnapshot> stateOpt = stateStore.get(message.activityId(), message.skuId(),
                message.userId());
        if (stateOpt.isEmpty()) {
            return false;
        }
        StateSnapshot state = stateOpt.get();
        if (state.status() != SeckillStateStatus.PENDING) {
            return true;
        }
        if (!message.attempt().equals(state.attempt())) {
            log.warn("stale seckill message dropped. msgAttempt={}, stateAttempt={}, "
                            + "activityId={}, skuId={}, userId={}",
                    message.attempt(), state.attempt(), message.activityId(), message.skuId(),
                    message.userId());
            return true;
        }
        return false;
    }

    private void transitionSuccess(SeckillOrderMessage message, String orderNo) {
        boolean transitioned = luaExecutor.markSuccess(message.activityId(), message.skuId(),
                message.userId(), message.attempt(), orderNo);
        if (!transitioned) {
            log.error("state transition to SUCCESS failed. attempt={}, orderNo={}",
                    message.attempt(), orderNo);
        }
        stateStore.zremPending(message.activityId(), message.skuId(), message.userId(),
                message.attempt());
    }

    private void transitionFailure(SeckillOrderMessage message) {
        boolean transitioned = luaExecutor.markFailed(message.activityId(), message.skuId(),
                message.userId(), message.attempt());
        if (!transitioned) {
            log.error("state transition to FAILED failed. attempt={}", message.attempt());
        }
        stateStore.zremPending(message.activityId(), message.skuId(), message.userId(),
                message.attempt());
    }
}
