package com.mall.seckill.core.service.order;

import com.mall.seckill.core.service.base.OrderNoGenerator;

import com.mall.seckill.core.service.base.SeckillAttemptClaimService;

import com.mall.seckill.api.enums.OrderStatus;
import com.mall.seckill.core.entity.SeckillOrder;
import com.mall.seckill.core.message.SeckillOrderMessage;
import com.mall.seckill.core.redis.RedisDistributedLock;
import com.mall.seckill.core.redis.SeckillKeyBuilder;
import com.mall.seckill.core.redis.SeckillLuaExecutor;
import com.mall.seckill.core.redis.SeckillStateStore;
import com.mall.seckill.core.repository.SeckillOrderRepository;
import com.mall.seckill.core.state.SeckillStateStatus;
import com.mall.seckill.core.state.StateSnapshot;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

import java.util.Optional;
import java.util.UUID;

/**
 * DCL 版消费者：
 * - msgIdSet（attempt）预检；
 * - state 必须为本次 attempt 的 PENDING；
 * - 用户+SKU 锁 + 锁内 DCL；
 * - DB 事务成功 -> 按订单状态写终态；
 * - DB 事务失败 -> 先查 active 订单：有单按订单状态收敛；无单 claimFailed，
 *   由 attempt 表唯一键裁决（ORDERED 则按订单状态收敛，FAILED 则 markFailed）；
 * - claim 自身遇到 DB 异常（含等待未提交 ORDERED 的行锁超时）时保留 PENDING，交给恢复 Job。
 * - 锁忙时短暂重试，仍失败则保留 pending，交给恢复 Job 稍后处理。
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
    private final SeckillAttemptClaimService attemptClaimService;
    private final OrderNoGenerator orderNoGenerator;

    public SeckillOrderMessageHandler(SeckillOrderRepository orderRepository,
                                      SeckillOrderTxService txService,
                                      SeckillLuaExecutor luaExecutor,
                                      SeckillStateStore stateStore,
                                      SeckillKeyBuilder keys,
                                      RedisDistributedLock lock,
                                      SeckillAttemptClaimService attemptClaimService,
                                      OrderNoGenerator orderNoGenerator) {
        this.orderRepository = orderRepository;
        this.txService = txService;
        this.luaExecutor = luaExecutor;
        this.stateStore = stateStore;
        this.keys = keys;
        this.lock = lock;
        this.attemptClaimService = attemptClaimService;
        this.orderNoGenerator = orderNoGenerator;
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
                convergeToExistingOrder(message, existing.get());
                return;
            }

            try {
                // 订单号在事务外生成，避免持有 seckill_stock 行锁时等待 Redis INCR
                SeckillOrder order = txService.create(message, orderNoGenerator.next());
                convergeToExistingOrder(message, order);
            } catch (RuntimeException e) {
                handleTransactionFailure(message, e);
            }
        } finally {
            lock.unlock(lockKey, token);
        }
    }

    /**
     * 事务抛异常不等于“确定回滚”，但订单与 ORDERED 在同一事务：
     * claimFailed 的 INSERT 会撞已提交的 ORDERED，或等待未提交的 ORDERED，
     * 因此由 attempt 主键裁决最终结果，不依赖 winner 订单是否可见。
     * 只有 claim 本身写不进去时才保留 PENDING。
     */
    private void handleTransactionFailure(SeckillOrderMessage message, RuntimeException cause) {
        Optional<SeckillOrder> winner;
        try {
            winner = orderRepository.findByActivitySkuUser(
                    message.activityId(), message.skuId(), message.userId());
        } catch (RuntimeException dbError) {
            log.error("transaction failed and DB re-check failed, leave PENDING. attempt={}",
                    message.attempt(), dbError);
            return;
        }
        if (winner.isPresent()) {
            log.warn("transaction failed but active order exists, converge by order status. "
                    + "attempt={}, orderNo={}", message.attempt(), winner.get().orderNo());
            convergeToExistingOrder(message, winner.get());
            return;
        }

        try {
            SeckillAttemptClaimService.ClaimResult claim = attemptClaimService.claimFailed(
                    message.attempt(), message.activityId(), message.skuId(), message.userId());
            if (claim.ordered()) {
                log.warn("transaction failed but attempt is ORDERED, converge by order. "
                        + "attempt={}, orderNo={}", message.attempt(), claim.orderNo());
                transitionByOrderNo(message, claim.orderNo());
            } else {
                log.warn("transaction failed without active order, attempt claimed FAILED. attempt={}",
                        message.attempt(), cause);
                transitionFailure(message);
            }
        } catch (DataAccessException dbError) {
            log.warn("claim failed attempt hit DB error, leave PENDING for recovery. attempt={}",
                    message.attempt(), dbError);
        }
    }

    /**
     * 已存在活跃订单时按订单收敛，但必须先确认订单属于本 attempt：
     * attempt 不同说明 state 曾丢失后用户重试过，本次预占是多余的，必须释放库存，
     * 否则这份预占会永久吞掉一个库存单位。
     */
    private void convergeToExistingOrder(SeckillOrderMessage message, SeckillOrder order) {
        if (java.util.Objects.equals(order.attemptId(), message.attempt())) {
            transitionByOrderStatus(message, order);
            return;
        }
        boolean ok = luaExecutor.supersede(message.activityId(), message.skuId(),
                message.userId(), message.attempt(), "SUCCESS:" + order.orderNo());
        if (!ok) {
            log.warn("superseded attempt release skipped, state changed. attempt={}, orderNo={}",
                    message.attempt(), order.orderNo());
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

    private void transitionByOrderNo(SeckillOrderMessage message, String orderNo) {
        if (orderNo == null || orderNo.isBlank()) {
            log.warn("attempt ORDERED without orderNo, leave PENDING. attempt={}", message.attempt());
            return;
        }
        Optional<SeckillOrder> order = orderRepository.findByOrderNo(orderNo);
        if (order.isEmpty()) {
            log.warn("attempt ORDERED but order missing, leave PENDING. attempt={}, orderNo={}",
                    message.attempt(), orderNo);
            return;
        }
        transitionByOrderStatus(message, order.get());
    }

    private void transitionByOrderStatus(SeckillOrderMessage message, SeckillOrder order) {
        OrderStatus status = OrderStatus.fromCode(order.status());
        switch (status) {
            case CANCELLED -> transitionCancelled(message, order.orderNo());
            case REFUNDED -> transitionRefunded(message, order.orderNo());
            default -> transitionSuccess(message, order.orderNo());
        }
    }

    private void transitionCancelled(SeckillOrderMessage message, String orderNo) {
        boolean ok = luaExecutor.markCancelled(message.activityId(), message.skuId(),
                message.userId(), message.attempt(), orderNo);
        if (!ok) {
            log.warn("state is not cancellable, skip CANCELLED write. attempt={}, orderNo={}",
                    message.attempt(), orderNo);
        }
    }

    private void transitionRefunded(SeckillOrderMessage message, String orderNo) {
        boolean ok = luaExecutor.markRefunded(message.activityId(), message.skuId(),
                message.userId(), message.attempt(), orderNo);
        if (!ok) {
            log.warn("state is not refundable, skip REFUNDED write. attempt={}, orderNo={}",
                    message.attempt(), orderNo);
        }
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
