package com.mall.seckill.core.service.job;

import com.mall.seckill.core.service.base.SeckillAttemptClaimService;

import com.mall.seckill.api.enums.OrderStatus;
import com.mall.seckill.core.entity.SeckillActivity;
import com.mall.seckill.core.entity.SeckillAttempt;
import com.mall.seckill.core.entity.SeckillOrder;
import com.mall.seckill.core.entity.SeckillSku;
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

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * pending 超时恢复 Job：
 * - 以数据库订单和 attempt 表为事实，修复 Redis 与 DB 之间的漂移；
 * - DB 有单 -> 补写 SUCCESS / CANCELLED / REFUNDED（退款不回补秒杀库存）；
 * - DB 无单且无 ORDERED -> 锁内 claim FAILED 并回补库存；
 * - state 已缺失 -> 用 pending 清单作为凭据，幂等回补库存。
 *
 * <p>Job 与消费者共用用户+SKU 锁，并且 claim 也必须在锁内：
 * 否则 Job 可能抢在消费者事务提交前写入 FAILED，把本来能成功的单判失败。</p>
 */
@Service
public class SeckillPendingRecoveryService {

    private static final Logger log = LoggerFactory.getLogger(SeckillPendingRecoveryService.class);
    private final AtomicLong activityCursor = new AtomicLong(0);

    private final StringRedisTemplate redis;
    private final SeckillKeyBuilder keys;
    private final SeckillStateStore stateStore;
    private final SeckillLuaExecutor luaExecutor;
    private final SeckillOrderRepository orderRepository;
    private final SeckillActivityRepository activityRepository;
    private final SeckillSkuRepository skuRepository;
    private final RedisDistributedLock lock;
    private final SeckillProperties properties;
    private final SeckillAttemptClaimService attemptClaimService;

    public SeckillPendingRecoveryService(StringRedisTemplate redis,
                                         SeckillKeyBuilder keys,
                                         SeckillStateStore stateStore,
                                         SeckillLuaExecutor luaExecutor,
                                         SeckillOrderRepository orderRepository,
                                         SeckillActivityRepository activityRepository,
                                         SeckillSkuRepository skuRepository,
                                         RedisDistributedLock lock,
                                         SeckillProperties properties,
                                         SeckillAttemptClaimService attemptClaimService) {
        this.redis = redis;
        this.keys = keys;
        this.stateStore = stateStore;
        this.luaExecutor = luaExecutor;
        this.orderRepository = orderRepository;
        this.activityRepository = activityRepository;
        this.skuRepository = skuRepository;
        this.lock = lock;
        this.properties = properties;
        this.attemptClaimService = attemptClaimService;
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

        if (state.isPresent()) {
            StateSnapshot snapshot = state.get();
            if (snapshot.status() == SeckillStateStatus.PENDING
                    && (snapshot.attempt() == null || snapshot.attempt().equals(attempt))) {
                return recoverPending(activityId, skuId, userId, attempt, member);
            }
        }
        // state 缺失、已是终态、或已被新 attempt 接管：
        // 旧 member 可能尚未结案，必须在锁内按 DB 事实判定是否回补。
        return recoverOrphanedMember(activityId, skuId, userId, attempt, member);
    }

    /**
     * 旧 member 的 state 已不是本 attempt 的 PENDING：
     * 与消费者共用同一把用户锁后再按 DB 事实修复——
     * ZREM 只能保证“只处理一次”，不能阻止与在途消费事务交叉。
     */
    private boolean recoverOrphanedMember(long activityId, long skuId, long userId,
                                          String attempt, String member) {
        String lockKey = keys.lockKey(activityId, skuId, userId);
        String lockToken = UUID.randomUUID().toString();
        if (!lock.tryLock(lockKey, lockToken)) {
            // 消费者可能正在处理，下一轮再看
            return false;
        }
        try {
            return settleOrphanedUnderLock(activityId, skuId, userId, attempt, member);
        } finally {
            lock.unlock(lockKey, lockToken);
        }
    }

    /**
     * 前提：已持有用户+SKU 锁。
     * 结算一个“当前 state 已不是本 attempt PENDING”的旧 member：
     * - 本 attempt 有订单 -> 不补库存，只在 state 仍为空时补写订单终态；
     * - 其它 attempt 有活跃订单 -> 本预占多余，回补库存，不覆盖对方 state；
     * - 没有任何订单 -> claimFailed 后回补库存。
     */
    private boolean settleOrphanedUnderLock(long activityId, long skuId, long userId,
                                            String attempt, String member) {
        Optional<StateSnapshot> recheck;
        try {
            recheck = stateStore.get(activityId, skuId, userId);
        } catch (RuntimeException e) {
            log.warn("recheck state failed, retry next round. member={}", member, e);
            return false;
        }
        if (recheck.isPresent()) {
            StateSnapshot current = recheck.get();
            if (current.status() == SeckillStateStatus.PENDING
                    && (current.attempt() == null || attempt.equals(current.attempt()))) {
                // 又变回本 attempt 的活跃预占，交给正常路径
                return true;
            }
            // 否则 state 已被新 attempt 接管或已是终态：
            // 继续走 DB 判定，结算本 attempt 的旧预占；repair Lua 不会覆盖新 attempt 的 state。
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
                SeckillOrder order = active.get();
                targetState = "SUCCESS:" + order.orderNo();
                // 订单属于另一个 attempt 时，本 attempt 的预占是多余的，必须回补；
                // 只有查询间订单刚好提交、attempt 一致时才保持不补。
                restoreStock = !attempt.equals(order.attemptId());
                orderNo = order.orderNo();
            }
        }

        if (targetState.isEmpty() && restoreStock) {
            try {
                SeckillAttemptClaimService.ClaimResult claim = attemptClaimService.claimFailed(
                        attempt, activityId, skuId, userId);
                if (claim.ordered()) {
                    Optional<SeckillOrder> claimedOrder =
                            orderRepository.findByOrderNo(claim.orderNo());
                    if (claimedOrder.isEmpty()) {
                        log.warn("attempt ORDERED but order missing during repair, retry next round. "
                                + "attempt={}, orderNo={}", attempt, claim.orderNo());
                        return false;
                    }
                    SeckillOrder resolved = claimedOrder.get();
                    OrderStatus status = OrderStatus.fromCode(resolved.status());
                    switch (status) {
                        case CANCELLED -> {
                            targetState = "CANCELLED:" + resolved.orderNo();
                            orderNo = resolved.orderNo();
                        }
                        case REFUNDED -> {
                            targetState = "REFUNDED:" + resolved.orderNo();
                            restoreStock = false;
                            orderNo = resolved.orderNo();
                        }
                        default -> {
                            targetState = "SUCCESS:" + resolved.orderNo();
                            restoreStock = false;
                            orderNo = resolved.orderNo();
                        }
                    }
                }
            } catch (RuntimeException e) {
                log.warn("claim failed attempt before repair failed, retry next round. "
                        + "attempt={}", attempt, e);
                return false;
            }
        }

        try {
            int repaired = luaExecutor.repairMissingReservation(activityId, skuId, userId,
                    attempt, targetState, restoreStock);
            if (repaired == 1) {
                log.warn("repaired orphaned reservation. activityId={}, skuId={}, userId={}, attempt={}, "
                                + "orderNo={}, targetState={}, restoreStock={}",
                        activityId, skuId, userId, attempt, orderNo, targetState, restoreStock);
            } else if (repaired == 2) {
                log.warn("repaired orphaned reservation but stock key absent, quota not restored. "
                                + "activityId={}, skuId={}, userId={}, attempt={}, orderNo={}",
                        activityId, skuId, userId, attempt, orderNo);
            }
        } catch (RuntimeException e) {
            log.error("repair orphaned reservation failed, retry next round. member={}", member, e);
            return false;
        }
        return true;
    }

    /**
     * PENDING 的收敛必须整体在用户+SKU 锁内：
     * 锁内重新确认 state/order/attempt，最后才 claimFailed。
     * 这样 Job 不会与正在提交订单的消费者交叉，attempt 主键只是最后保险。
     */
    private boolean recoverPending(long activityId, long skuId, long userId,
                                   String attempt, String member) {
        String lockKey = keys.lockKey(activityId, skuId, userId);
        String lockToken = UUID.randomUUID().toString();
        if (!lock.tryLock(lockKey, lockToken)) {
            // 消费者可能正在处理，保留 pending 下一轮再看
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
            if (recheck.isEmpty()) {
                // state 缺失：同一把锁内直接按 DB 事实结算，不能只清 pending 凭据
                return settleOrphanedUnderLock(activityId, skuId, userId, attempt, member);
            }
            if (recheck.get().status() != SeckillStateStatus.PENDING
                    || (recheck.get().attempt() != null
                        && !attempt.equals(recheck.get().attempt()))) {
                // 当前 member 已过期（新 attempt 接管或已有终态）：
                // 仍要按 DB 判定本 attempt 是否有订单，决定是否回补库存。
                return settleOrphanedUnderLock(activityId, skuId, userId, attempt, member);
            }

            Optional<SeckillOrder> byAttempt;
            try {
                byAttempt = orderRepository.findByAttemptId(attempt);
            } catch (RuntimeException e) {
                log.warn("query order by attempt failed, retry next round. attempt={}", attempt, e);
                return false;
            }
            if (byAttempt.isPresent()) {
                transitionByOrderStatus(activityId, skuId, userId, attempt, byAttempt.get());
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
                SeckillOrder order = active.get();
                if (attempt.equals(order.attemptId())) {
                    transitionSuccess(activityId, skuId, userId, attempt, order.orderNo());
                } else {
                    supersede(activityId, skuId, userId, attempt, order);
                }
                return true;
            }

            Optional<SeckillAttempt> claim;
            try {
                claim = attemptClaimService.find(attempt);
            } catch (RuntimeException e) {
                log.warn("read attempt failed, retry next round. attempt={}", attempt, e);
                return false;
            }
            if (claim.isPresent()) {
                if (claim.get().status() == SeckillAttempt.STATUS_ORDERED) {
                    return transitionByOrderNo(activityId, skuId, userId, attempt,
                            claim.get().orderNo());
                }
                // 已经是 FAILED：只补 Redis 终态，不再重复写 attempt
                markFailed(activityId, skuId, userId, attempt);
                return true;
            }

            SeckillAttemptClaimService.ClaimResult claimed = attemptClaimService.claimFailed(
                    attempt, activityId, skuId, userId);
            if (claimed.ordered()) {
                return transitionByOrderNo(activityId, skuId, userId, attempt, claimed.orderNo());
            }
            log.warn("pending timeout without order, attempt claimed FAILED. activityId={}, "
                            + "skuId={}, userId={}, attempt={}",
                    activityId, skuId, userId, attempt);
            markFailed(activityId, skuId, userId, attempt);
            return true;
        } finally {
            lock.unlock(lockKey, lockToken);
        }
    }

    /**
     * PENDING attempt 与活跃订单不一致：本次预占是多余的，释放并写回旧订单终态。
     */
    private void supersede(long activityId, long skuId, long userId, String attempt,
                           SeckillOrder order) {
        try {
            boolean ok = luaExecutor.supersede(activityId, skuId, userId, attempt,
                    "SUCCESS:" + order.orderNo());
            if (!ok) {
                log.warn("supersede skipped, state changed. activityId={}, skuId={}, userId={}, "
                                + "attempt={}, orderNo={}",
                        activityId, skuId, userId, attempt, order.orderNo());
            }
        } catch (RuntimeException e) {
            log.error("supersede failed. attempt={}, orderNo={}", attempt, order.orderNo(), e);
        }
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

    private void markFailed(long activityId, long skuId, long userId, String attempt) {
        try {
            boolean ok = luaExecutor.markFailed(activityId, skuId, userId, attempt);
            if (!ok) {
                log.warn("mark FAILED skipped, state changed. attempt={}", attempt);
            }
        } catch (RuntimeException e) {
            log.error("mark FAILED failed. attempt={}", attempt, e);
        }
    }

    private boolean transitionByOrderNo(long activityId, long skuId, long userId,
                                        String attempt, String orderNo) {
        if (orderNo == null || orderNo.isBlank()) {
            log.warn("attempt ORDERED without orderNo, retry next round. attempt={}", attempt);
            return false;
        }
        Optional<SeckillOrder> order = orderRepository.findByOrderNo(orderNo);
        if (order.isEmpty()) {
            log.warn("attempt ORDERED but order missing, retry next round. attempt={}, orderNo={}",
                    attempt, orderNo);
            return false;
        }
        transitionByOrderStatus(activityId, skuId, userId, attempt, order.get());
        return true;
    }

    private void transitionByOrderStatus(long activityId, long skuId, long userId,
                                         String attempt, SeckillOrder order) {
        OrderStatus status = OrderStatus.fromCode(order.status());
        switch (status) {
            case CANCELLED -> transitionCancelled(activityId, skuId, userId, attempt,
                    order.orderNo());
            case REFUNDED -> transitionRefunded(activityId, skuId, userId, attempt,
                    order.orderNo());
            default -> transitionSuccess(activityId, skuId, userId, attempt, order.orderNo());
        }
    }

    private void clearMember(long activityId, long skuId, String member) {
        try {
            redis.opsForZSet().remove(keys.pendingKey(activityId, skuId), member);
        } catch (RuntimeException e) {
            log.warn("clear pending member failed. member={}", member, e);
        }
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
