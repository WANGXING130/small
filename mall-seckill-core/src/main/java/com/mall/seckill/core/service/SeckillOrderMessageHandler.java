package com.mall.seckill.core.service;

import com.mall.seckill.core.entity.SeckillOrder;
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
import org.springframework.stereotype.Service;

import java.util.Optional;
import java.util.UUID;

/**
 * DCL 版消费者：
 * - msgIdSet（attempt）预检；
 * - state 必须为本次 attempt 的 PENDING；
 * - 用户+SKU 锁 + 锁内 DCL；
 * - DB 事务成功 -> SUCCESS + SADD；失败 -> 先查 active 订单，有单 Success，无单 Failed；
 * - 锁忙时先短暂重试，仍失败则保留 pending，交给恢复 Job 稍后处理。
 */
@Service
public class SeckillOrderMessageHandler {

    private static final Logger log = LoggerFactory.getLogger(SeckillOrderMessageHandler.class);
    private static final int LOCK_MAX_ATTEMPTS = 3;
    private static final long LOCK_RETRY_SLEEP_MILLIS = 50L;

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
        if (stateStore.isProcessed(message.activityId(), message.skuId(), message.attempt())) {
            return;
        }
        if (!canProcess(message)) {
            return;
        }

        String lockKey = keys.lockKey(message.activityId(), message.skuId(), message.userId());
        String token = UUID.randomUUID().toString();
        if (!tryLockWithRetry(lockKey, token)) {
            log.warn("seckill lock busy, leave PENDING for recovery job. activityId={}, skuId={}, userId={}, attempt={}",
                    message.activityId(), message.skuId(), message.userId(), message.attempt());
            return;
        }

        try {
            if (stateStore.isProcessed(message.activityId(), message.skuId(), message.attempt())) {
                return;
            }
            if (!canProcess(message)) {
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
            } catch (RuntimeException e) {
                Optional<SeckillOrder> winner;
                try {
                    winner = orderRepository.findByActivitySkuUser(
                            message.activityId(), message.skuId(), message.userId());
                } catch (RuntimeException dbError) {
                    log.error("transaction failed and DB re-check failed, give up. attempt={}",
                            message.attempt(), dbError);
                    return;
                }
                if (winner.isPresent()) {
                    log.warn("transaction lost arbitration but active order exists, mark SUCCESS. attempt={}, orderNo={}",
                            message.attempt(), winner.get().orderNo());
                    transitionSuccess(message, winner.get().orderNo());
                } else {
                    log.warn("transaction failed without active order, mark FAILED. attempt={}", message.attempt(), e);
                    transitionFailure(message);
                }
            }
        } finally {
            lock.unlock(lockKey, token);
        }
    }

    /**
     * 锁忙通常只是同一用户+SKU 的重复消息在排队，短暂重试即可；
     * 仍拿不到就放弃本次消费，但不能删除 pending 记录。
     */
    private boolean tryLockWithRetry(String lockKey, String token) {
        for (int attempt = 1; attempt <= LOCK_MAX_ATTEMPTS; attempt++) {
            if (lock.tryLock(lockKey, token)) {
                return true;
            }
            if (attempt < LOCK_MAX_ATTEMPTS) {
                try {
                    Thread.sleep(LOCK_RETRY_SLEEP_MILLIS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
        }
        return false;
    }

    private boolean canProcess(SeckillOrderMessage message) {
        Optional<StateSnapshot> state = stateStore.get(message.activityId(), message.skuId(),
                message.userId());
        if (state.isEmpty()) {
            log.warn("state missing, drop message. activityId={}, skuId={}, userId={}, attempt={}",
                    message.activityId(), message.skuId(), message.userId(), message.attempt());
            return false;
        }
        if (state.get().status() != SeckillStateStatus.PENDING) {
            return false;
        }
        String owner = state.get().attempt();
        if (owner != null && !owner.equals(message.attempt())) {
            log.warn("state belongs to another attempt, drop stale message. activityId={}, skuId={}, "
                            + "userId={}, attempt={}, owner={}",
                    message.activityId(), message.skuId(), message.userId(),
                    message.attempt(), owner);
            return false;
        }
        return true;
    }

    private void transitionSuccess(SeckillOrderMessage message, String orderNo) {
        boolean ok = luaExecutor.markSuccess(message.activityId(), message.skuId(),
                message.userId(), message.attempt(), orderNo);
        if (!ok) {
            log.warn("state is not PENDING, skip SUCCESS write. attempt={}, orderNo={}",
                    message.attempt(), orderNo);
        }
    }

    private void transitionFailure(SeckillOrderMessage message) {
        boolean ok = luaExecutor.markFailed(message.activityId(), message.skuId(),
                message.userId(), message.attempt());
        if (!ok) {
            log.warn("state is not PENDING, skip FAILED write. attempt={}", message.attempt());
        }
    }
}
