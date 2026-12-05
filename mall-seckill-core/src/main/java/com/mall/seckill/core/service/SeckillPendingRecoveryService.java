package com.mall.seckill.core.service;

import com.mall.seckill.api.enums.OrderStatus;
import com.mall.seckill.core.entity.SeckillActivity;
import com.mall.seckill.core.entity.SeckillOrder;
import com.mall.seckill.core.entity.SeckillSku;
import com.mall.seckill.core.mq.SeckillMessagePublisher;
import com.mall.seckill.core.mq.SeckillOrderMessage;
import com.mall.seckill.core.properties.SeckillProperties;
import com.mall.seckill.core.redis.RedisDistributedLock;
import com.mall.seckill.core.redis.SeckillKeyBuilder;
import com.mall.seckill.core.redis.SeckillLuaExecutor;
import com.mall.seckill.core.redis.SeckillStateStore;
import com.mall.seckill.core.repository.SeckillActivityRepository;
import com.mall.seckill.core.repository.SeckillOrderRepository;
import com.mall.seckill.core.repository.SeckillSkuRepository;
import com.mall.seckill.core.state.SeckillStateStatus;
import com.mall.seckill.core.state.StateSnapshot;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * pending 超时恢复 Job：
 * - 以数据库订单为事实，修复 Redis 与 DB 之间的漂移；
 * - DB 有单 -> 补写 SUCCESS / CANCELLED / REFUNDED（退款不回补秒杀库存）；
 * - DB 无单 -> 有界重投，超过上限或活动结束后置 FAILED 并回补库存；
 * - state 已缺失 -> 用 pending 清单作为凭据，幂等回补库存。
 *
 * Job 与消费者共用用户+SKU 锁，避免并发改同一用户的状态。
 */
@Service
public class SeckillPendingRecoveryService {

    private static final Logger log = LoggerFactory.getLogger(SeckillPendingRecoveryService.class);
    private static final int QUANTITY = 1;
    private final AtomicLong activityCursor = new AtomicLong(0);

    private final StringRedisTemplate redis;
    private final SeckillKeyBuilder keys;
    private final SeckillStateStore stateStore;
    private final SeckillLuaExecutor luaExecutor;
    private final SeckillOrderRepository orderRepository;
    private final SeckillActivityRepository activityRepository;
    private final SeckillSkuRepository skuRepository;
    private final SeckillMessagePublisher publisher;
    private final RedisDistributedLock lock;
    private final SeckillActivityGuard activityGuard;
    private final SeckillProperties properties;

    public SeckillPendingRecoveryService(StringRedisTemplate redis,
                                         SeckillKeyBuilder keys,
                                         SeckillStateStore stateStore,
                                         SeckillLuaExecutor luaExecutor,
                                         SeckillOrderRepository orderRepository,
                                         SeckillActivityRepository activityRepository,
                                         SeckillSkuRepository skuRepository,
                                         SeckillMessagePublisher publisher,
                                         RedisDistributedLock lock,
                                         SeckillActivityGuard activityGuard,
                                         SeckillProperties properties) {
        this.redis = redis;
        this.keys = keys;
        this.stateStore = stateStore;
        this.luaExecutor = luaExecutor;
        this.orderRepository = orderRepository;
        this.activityRepository = activityRepository;
        this.skuRepository = skuRepository;
        this.publisher = publisher;
        this.lock = lock;
        this.activityGuard = activityGuard;
        this.properties = properties;
    }

    public int recover(int limit) {
        if (limit <= 0) {
            return 0;
        }
        long cutoff = System.currentTimeMillis() - properties.getPending().getTimeoutMillis();
        int batch = properties.getPending().getBatch();
        int handled = 0;

        long afterId = activityCursor.get();
        List<SeckillActivity> activities = activityRepository.findCompensatableAfter(
                LocalDateTime.now(), afterId, batch);
        if (activities.isEmpty()) {
            activityCursor.set(0);
            return 0;
        }

        boolean completedPage = true;
        for (SeckillActivity activity : activities) {
            if (handled >= limit) {
                completedPage = false;
                break;
            }
            List<SeckillSku> skus = skuRepository.findByActivityId(activity.id());
            for (SeckillSku sku : skus) {
                if (handled >= limit) {
                    completedPage = false;
                    break;
                }
                handled += recoverSku(activity.id(), sku.skuId(), cutoff, limit - handled);
            }
            if (!completedPage) {
                break;
            }
        }

        // 只有完整扫完当前页才推进游标，避免因 limit 提前退出而跳过后半页
        if (completedPage) {
            if (activities.size() < batch) {
                activityCursor.set(0);
            } else {
                activityCursor.set(activities.get(activities.size() - 1).id());
            }
        }
        return handled;
    }

    private int recoverSku(long activityId, long skuId, long cutoff, int limit) {
        Set<String> members;
        try {
            members = redis.opsForZSet().rangeByScore(keys.pendingKey(activityId, skuId),
                    0, cutoff, 0, limit);
        } catch (RuntimeException e) {
            log.warn("read pending set failed, retry next round. activityId={}, skuId={}",
                    activityId, skuId, e);
            return 0;
        }
        if (members == null || members.isEmpty()) {
            return 0;
        }
        int handled = 0;
        for (String member : members) {
            try {
                if (recoverMember(activityId, skuId, member)) {
                    handled++;
                }
            } catch (RuntimeException e) {
                log.error("recover pending member failed, retry next round. activityId={}, skuId={}, member={}",
                        activityId, skuId, member, e);
            }
        }
        return handled;
    }

    private boolean recoverMember(long activityId, long skuId, String member) {
        int sep = member.indexOf(':');
        if (sep <= 0 || sep >= member.length() - 1) {
            clearMember(activityId, skuId, member);
            return false;
        }
        long userId;
        try {
            userId = Long.parseLong(member.substring(0, sep));
        } catch (NumberFormatException e) {
            clearMember(activityId, skuId, member);
            return false;
        }
        String attempt = member.substring(sep + 1);

        Optional<StateSnapshot> state;
        try {
            state = stateStore.get(activityId, skuId, userId);
        } catch (RuntimeException e) {
            log.warn("read state failed, retry next round. member={}", member, e);
            return false;
        }

        if (state.isEmpty()) {
            return recoverMissingState(activityId, skuId, userId, attempt, member);
        }

        StateSnapshot snapshot = state.get();
        if (snapshot.status() != SeckillStateStatus.PENDING) {
            clearMember(activityId, skuId, member);
            return true;
        }
        if (snapshot.attempt() != null && !snapshot.attempt().equals(attempt)) {
            // pending 清单里是旧 attempt，当前 PENDING 已被新请求接管
            clearMember(activityId, skuId, member);
            return true;
        }
        return recoverPending(activityId, skuId, userId, attempt, member);
    }

    /**
     * state 缺失：必须与消费者共用同一把用户锁后再修复——
     * ZREM 只能保证“只处理一次”，不能阻止与在途消费事务交叉。
     */
    private boolean recoverMissingState(long activityId, long skuId, long userId,
                                        String attempt, String member) {
        String lockKey = keys.lockKey(activityId, skuId, userId);
        String lockToken = UUID.randomUUID().toString();
        if (!lock.tryLock(lockKey, lockToken)) {
            // 消费者可能正在处理，下一轮再看
            return false;
        }
        try {
            Optional<StateSnapshot> recheck;
            try {
                recheck = stateStore.get(activityId, skuId, userId);
            } catch (RuntimeException e) {
                log.warn("recheck state failed, retry next round. member={}", member, e);
                return false;
            }
            if (recheck.isPresent()) {
                // 状态已恢复（可能是新 attempt），下一轮按状态清理 pending
                return true;
            }

            Optional<SeckillOrder> byAttempt;
            try {
                byAttempt = orderRepository.findByAttemptId(attempt);
            } catch (RuntimeException e) {
                log.warn("query order by attempt failed, retry next round. attempt={}", attempt, e);
                return false;
            }

            String targetState = "";
            boolean restoreStock = true;
            String orderNo = null;
            if (byAttempt.isPresent()) {
                SeckillOrder order = byAttempt.get();
                if (isActive(order.status())) {
                    targetState = "SUCCESS:" + order.orderNo();
                    restoreStock = false;
                    orderNo = order.orderNo();
                } else if (isCancelled(order.status())) {
                    // 取消时 state 已缺失，Redis 库存当时没回补，这里补上
                    targetState = "CANCELLED:" + order.orderNo();
                    orderNo = order.orderNo();
                } else if (isRefunded(order.status())) {
                    // 退款只回补普通库存，不把商品放回秒杀池
                    targetState = "REFUNDED:" + order.orderNo();
                    restoreStock = false;
                    orderNo = order.orderNo();
                }
            } else {
                Optional<SeckillOrder> active;
                try {
                    active = orderRepository.findByActivitySkuUser(activityId, skuId, userId);
                } catch (RuntimeException e) {
                    log.warn("query active order failed, retry next round. activityId={}, skuId={}, userId={}",
                            activityId, skuId, userId, e);
                    return false;
                }
                if (active.isPresent()) {
                    targetState = "SUCCESS:" + active.get().orderNo();
                    restoreStock = false;
                    orderNo = active.get().orderNo();
                }
            }

            try {
                int repaired = luaExecutor.repairMissingReservation(activityId, skuId, userId,
                        attempt, targetState, restoreStock);
                if (repaired == 1) {
                    log.warn("repaired missing state. activityId={}, skuId={}, userId={}, attempt={}, "
                                    + "orderNo={}, targetState={}, restoreStock={}",
                            activityId, skuId, userId, attempt, orderNo, targetState, restoreStock);
                } else if (repaired == 2) {
                    log.warn("repaired missing state but stock key absent, quota not restored. "
                                    + "activityId={}, skuId={}, userId={}, attempt={}, orderNo={}",
                            activityId, skuId, userId, attempt, orderNo);
                }
            } catch (RuntimeException e) {
                log.error("repair missing state failed, retry next round. member={}", member, e);
                return false;
            }
            return true;
        } finally {
            lock.unlock(lockKey, lockToken);
        }
    }

    private boolean recoverPending(long activityId, long skuId, long userId,
                                   String attempt, String member) {
        Optional<SeckillOrder> byAttempt;
        try {
            byAttempt = orderRepository.findByAttemptId(attempt);
        } catch (RuntimeException e) {
            log.warn("query order by attempt failed, retry next round. attempt={}", attempt, e);
            return false;
        }
        if (byAttempt.isPresent()) {
            SeckillOrder order = byAttempt.get();
            if (isActive(order.status())) {
                transitionSuccess(activityId, skuId, userId, attempt, order.orderNo());
            } else if (isCancelled(order.status())) {
                transitionCancelled(activityId, skuId, userId, attempt, order.orderNo());
            } else if (isRefunded(order.status())) {
                transitionRefunded(activityId, skuId, userId, attempt, order.orderNo());
            } else {
                clearMember(activityId, skuId, member);
            }
            return true;
        }

        Optional<SeckillOrder> active;
        try {
            active = orderRepository.findByActivitySkuUser(activityId, skuId, userId);
        } catch (RuntimeException e) {
            log.warn("query active order failed, retry next round. activityId={}, skuId={}, userId={}",
                    activityId, skuId, userId, e);
            return false;
        }
        if (active.isPresent()) {
            transitionSuccess(activityId, skuId, userId, attempt, active.get().orderNo());
            return true;
        }
        return republishOrFail(activityId, skuId, userId, attempt, member);
    }

    private boolean republishOrFail(long activityId, long skuId, long userId,
                                    String attempt, String member) {
        String lockKey = keys.lockKey(activityId, skuId, userId);
        String lockToken = UUID.randomUUID().toString();
        if (!lock.tryLock(lockKey, lockToken)) {
            // 消费者可能正在处理，保留 pending 下一轮再看
            return false;
        }

        boolean publish = false;
        try {
            Optional<StateSnapshot> recheck;
            try {
                recheck = stateStore.get(activityId, skuId, userId);
            } catch (RuntimeException e) {
                log.warn("recheck state failed, retry next round. member={}", member, e);
                return false;
            }
            if (recheck.isEmpty()
                    || recheck.get().status() != SeckillStateStatus.PENDING
                    || (recheck.get().attempt() != null
                        && !attempt.equals(recheck.get().attempt()))) {
                // 状态已经变化，下一轮按终态清理
                return true;
            }

            Optional<SeckillOrder> byAttempt = orderRepository.findByAttemptId(attempt);
            if (byAttempt.isPresent()) {
                if (isActive(byAttempt.get().status())) {
                    transitionSuccess(activityId, skuId, userId, attempt, byAttempt.get().orderNo());
                } else if (isCancelled(byAttempt.get().status())) {
                    transitionCancelled(activityId, skuId, userId, attempt, byAttempt.get().orderNo());
                } else if (isRefunded(byAttempt.get().status())) {
                    transitionRefunded(activityId, skuId, userId, attempt, byAttempt.get().orderNo());
                } else {
                    clearMember(activityId, skuId, member);
                }
                return true;
            }

            Optional<SeckillOrder> active = orderRepository.findByActivitySkuUser(activityId, skuId, userId);
            if (active.isPresent()) {
                transitionSuccess(activityId, skuId, userId, attempt, active.get().orderNo());
                return true;
            }

            long retries = incrementRetry(activityId, skuId, member);
            if (retries > properties.getPending().getMaxRetry() || !windowOpen(activityId)) {
                log.warn("pending retry exhausted or activity closed, mark FAILED. activityId={}, "
                                + "skuId={}, userId={}, attempt={}, retries={}",
                        activityId, skuId, userId, attempt, retries);
                transitionFailure(activityId, skuId, userId, attempt);
                return true;
            }

            scheduleRetry(activityId, skuId, member);
            publish = true;
        } finally {
            lock.unlock(lockKey, lockToken);
        }

        if (publish) {
            try {
                publisher.publish(new SeckillOrderMessage(attempt, activityId, skuId, userId, QUANTITY));
                log.info("republished pending message. activityId={}, skuId={}, userId={}, attempt={}",
                        activityId, skuId, userId, attempt);
            } catch (RuntimeException e) {
                log.error("republish pending message failed, retry next round. activityId={}, "
                        + "skuId={}, userId={}, attempt={}", activityId, skuId, userId, attempt, e);
            }
        }
        return true;
    }

    private void transitionSuccess(long activityId, long skuId, long userId,
                                   String attempt, String orderNo) {
        try {
            boolean ok = luaExecutor.markSuccess(activityId, skuId, userId, attempt, orderNo);
            if (!ok) {
                log.warn("mark SUCCESS skipped, state changed. attempt={}, orderNo={}", attempt, orderNo);
            }
        } catch (RuntimeException e) {
            log.error("mark SUCCESS failed. attempt={}, orderNo={}", attempt, orderNo, e);
        }
    }

    private void transitionCancelled(long activityId, long skuId, long userId,
                                     String attempt, String orderNo) {
        try {
            boolean ok = luaExecutor.markCancelled(activityId, skuId, userId, attempt, orderNo);
            if (!ok) {
                log.warn("mark CANCELLED skipped, state changed. attempt={}, orderNo={}", attempt, orderNo);
            }
        } catch (RuntimeException e) {
            log.error("mark CANCELLED failed. attempt={}, orderNo={}", attempt, orderNo, e);
        }
    }

    private void transitionRefunded(long activityId, long skuId, long userId,
                                    String attempt, String orderNo) {
        try {
            boolean ok = luaExecutor.markRefunded(activityId, skuId, userId, attempt, orderNo);
            if (!ok) {
                log.warn("mark REFUNDED skipped, state changed. attempt={}, orderNo={}", attempt, orderNo);
            }
        } catch (RuntimeException e) {
            log.error("mark REFUNDED failed. attempt={}, orderNo={}", attempt, orderNo, e);
        }
    }

    private void transitionFailure(long activityId, long skuId, long userId, String attempt) {
        try {
            boolean ok = luaExecutor.markFailed(activityId, skuId, userId, attempt);
            if (!ok) {
                log.warn("mark FAILED skipped, state changed. attempt={}", attempt);
            }
        } catch (RuntimeException e) {
            log.error("mark FAILED failed. attempt={}", attempt, e);
        }
    }

    private long incrementRetry(long activityId, long skuId, String member) {
        try {
            Long value = redis.opsForHash().increment(keys.pendingRetryKey(activityId, skuId), member, 1);
            redis.expire(keys.pendingRetryKey(activityId, skuId),
                    Duration.ofHours(Math.max(1, properties.getState().getRetentionHours())));
            return value == null ? 1 : value;
        } catch (RuntimeException e) {
            log.warn("increment pending retry failed, treat as first retry. member={}", member, e);
            return 1;
        }
    }

    private void scheduleRetry(long activityId, long skuId, String member) {
        long nextAt = System.currentTimeMillis() + properties.getPending().getBackoffMillis();
        try {
            redis.opsForZSet().add(keys.pendingKey(activityId, skuId), member, nextAt);
        } catch (RuntimeException e) {
            log.warn("schedule pending retry failed. member={}", member, e);
        }
    }

    private void clearMember(long activityId, long skuId, String member) {
        try {
            redis.opsForZSet().remove(keys.pendingKey(activityId, skuId), member);
            redis.opsForHash().delete(keys.pendingRetryKey(activityId, skuId), member);
        } catch (RuntimeException e) {
            log.warn("clear pending member failed. member={}", member, e);
        }
    }

    private boolean windowOpen(long activityId) {
        return activityGuard.getWindow(activityId)
                .map(window -> window.contains(System.currentTimeMillis()))
                .orElse(false);
    }

    private static boolean isActive(int status) {
        return status == OrderStatus.PENDING_PAYMENT.getCode() || status == OrderStatus.PAID.getCode();
    }

    private static boolean isCancelled(int status) {
        return status == OrderStatus.CANCELLED.getCode();
    }

    private static boolean isRefunded(int status) {
        return status == OrderStatus.REFUNDED.getCode();
    }
}
