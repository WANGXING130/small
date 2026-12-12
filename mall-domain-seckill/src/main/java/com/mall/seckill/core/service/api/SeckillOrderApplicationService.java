package com.mall.seckill.core.service.api;

import com.mall.seckill.core.service.base.SeckillAttemptClaimService;

import com.mall.common.error.BizException;
import com.mall.common.error.ErrorCode;
import com.mall.seckill.api.dto.CreateSeckillOrderRequest;
import com.mall.seckill.api.dto.CreateSeckillOrderResponse;
import com.mall.seckill.api.dto.SeckillResultResponse;
import com.mall.seckill.api.enums.OrderStatus;
import com.mall.seckill.core.entity.SeckillAttempt;
import com.mall.seckill.core.entity.SeckillOrder;
import com.mall.seckill.core.mq.SeckillMessagePublisher;
import com.mall.seckill.core.message.SeckillOrderMessage;
import com.mall.seckill.core.properties.SeckillProperties;
import com.mall.seckill.core.redis.SeckillActivityGuard;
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
 * 秒杀下单编排（方案 A）：
 * 幂等键 = (activityId, skuId, userId)，服务端生成 attempt；发送结果未知时不回滚，保持 PENDING，由恢复 Job 到期 claim FAILED。
 */
@Service
public class SeckillOrderApplicationService {

    private static final Logger log = LoggerFactory.getLogger(SeckillOrderApplicationService.class);

    private final SeckillTokenService tokenService;
    private final SeckillActivityGuard activityGuard;
    private final SeckillStateStore stateStore;
    private final SeckillLuaExecutor luaExecutor;
    private final SeckillMessagePublisher publisher;
    private final SeckillOrderRepository orderRepository;
    private final SeckillProperties properties;
    private final SeckillAttemptClaimService attemptClaimService;

    public SeckillOrderApplicationService(SeckillTokenService tokenService,
                                          SeckillActivityGuard activityGuard,
                                          SeckillStateStore stateStore,
                                          SeckillLuaExecutor luaExecutor,
                                          SeckillMessagePublisher publisher,
                                          SeckillOrderRepository orderRepository,
                                          SeckillProperties properties,
                                          SeckillAttemptClaimService attemptClaimService) {
        this.tokenService = tokenService;
        this.activityGuard = activityGuard;
        this.stateStore = stateStore;
        this.luaExecutor = luaExecutor;
        this.publisher = publisher;
        this.orderRepository = orderRepository;
        this.properties = properties;
        this.attemptClaimService = attemptClaimService;
    }

    public CreateSeckillOrderResponse create(long userId, CreateSeckillOrderRequest request) {
        if (request.qty() != 1) {
            throw new BizException(ErrorCode.PARAM_ERROR, "每人每 SKU 限购 1 件");
        }

        long activityId = request.activityId();
        long skuId = request.skuId();
        long now = System.currentTimeMillis();

        Optional<StateSnapshot> existing = stateStore.get(activityId, skuId, userId);
        if (existing.isPresent()) {
            StateSnapshot state = existing.get();
            if (state.status() == SeckillStateStatus.PENDING) {
                Optional<AttemptOutcome> outcome = resolveAttempt(activityId, skuId, userId,
                        state.attempt());
                if (outcome.isPresent()) {
                    AttemptOutcome value = outcome.get();
                    return new CreateSeckillOrderResponse(value.status(), value.orderNo(),
                            value.failReason());
                }
            }
            if (state.status() == SeckillStateStatus.SUCCESS) {
                // DB 是最终事实：Redis SUCCESS 可能是关单 Redis 写失败后的残留
                Optional<SeckillOrder> latest = findOrderForState(state);
                if (latest.isPresent()) {
                    OrderStatus dbStatus = OrderStatus.fromCode(latest.get().status());
                    String dbState = statusName(dbStatus);
                    if (!SeckillStateStatus.SUCCESS.name().equals(dbState)) {
                        repairTerminalState(activityId, skuId, userId, dbState, latest.get());
                        return new CreateSeckillOrderResponse(dbState, latest.get().orderNo(), null);
                    }
                }
            }
            boolean retryable;
            if (state.status() == SeckillStateStatus.PENDING
                    || state.status() == SeckillStateStatus.SUCCESS
                    || state.status() == SeckillStateStatus.REFUNDED) {
                // 已退款是终态：退款只回补普通库存，不恢复秒杀购买资格
                retryable = false;
            } else {
                Optional<SeckillActivityGuard.ActivityWindow> window = activityGuard.getWindow(activityId);
                retryable = window.map(value -> value.contains(now)
                                && (state.status() == SeckillStateStatus.FAILED || value.releaseQuota()))
                        .orElse(false);
            }
            if (!retryable) {
                return toResponse(state);
            }
        }

        // 只有“新尝试”才校验令牌与活动窗口；PENDING/SUCCESS 的重复请求直接返回状态。
        tokenService.validate(userId, activityId, skuId, request.token());
        SeckillActivityGuard.ActivityWindow window = activityGuard.requireOpen(activityId);

        String attempt = UUID.randomUUID().toString();
        long ttlSeconds = stateTtlSeconds(window, now);
        String raw = luaExecutor.deduct(activityId, skuId, userId, attempt, ttlSeconds, now,
                window.releaseQuota());
        if ("SOLD_OUT".equals(raw)) {
            throw new BizException(ErrorCode.SOLD_OUT);
        }

        StateSnapshot state = StateSnapshot.parse(raw);
        if (state == null) {
            throw new BizException(ErrorCode.SYSTEM_BUSY);
        }

        boolean newlyPending = ("PENDING:" + attempt).equals(raw);
        if (newlyPending) {
            try {
                publisher.publish(new SeckillOrderMessage(attempt, activityId, skuId, userId, 1));
            } catch (RuntimeException e) {
                // 发送结果未知时不回滚，保持 PENDING。若消息实际已投递，消费者正常建单；
                // 若未投递，恢复 Job 到期 claim FAILED。重复消息由 attempt/唯一键幂等。
                log.error("publish seckill message failed, keep PENDING (no retry). attempt={}", attempt, e);
            }
        }
        return toResponse(state);
    }

    public SeckillResultResponse query(long userId, long activityId, long skuId) {
        try {
            Optional<StateSnapshot> state = stateStore.get(activityId, skuId, userId);
            if (state.isPresent()) {
                StateSnapshot snapshot = state.get();
                if (snapshot.status() == SeckillStateStatus.PENDING) {
                    Optional<SeckillOrder> repaired = tryRepairPending(userId, activityId, skuId, snapshot);
                    if (repaired.isPresent()) {
                        return new SeckillResultResponse(SeckillStateStatus.SUCCESS.name(),
                                repaired.get().orderNo(), null, System.currentTimeMillis());
                    }
                    Optional<AttemptOutcome> outcome = resolveAttempt(activityId, skuId, userId,
                            snapshot.attempt());
                    if (outcome.isPresent()) {
                        AttemptOutcome value = outcome.get();
                        return new SeckillResultResponse(value.status(), value.orderNo(),
                                value.failReason(), System.currentTimeMillis());
                    }
                } else {
                    // Redis 终态以 DB 为最终事实；顺带修复关单/退款写失败留下的残留
                    Optional<SeckillOrder> order = findOrderForState(snapshot);
                    if (order.isPresent()) {
                        String dbState = statusName(OrderStatus.fromCode(order.get().status()));
                        if (!dbState.equals(snapshot.status().name())) {
                            repairTerminalState(activityId, skuId, userId, dbState, order.get());
                        }
                        return new SeckillResultResponse(dbState, order.get().orderNo(), null,
                                System.currentTimeMillis());
                    }
                }
                return toResult(snapshot);
            }
        } catch (RuntimeException e) {
            log.warn("read seckill state failed, fallback to DB. activityId={}, skuId={}, userId={}",
                    activityId, skuId, userId, e);
        }

        Optional<SeckillOrder> order = orderRepository.findLatestByActivitySkuUser(activityId, skuId, userId);
        if (order.isPresent()) {
            String result = statusName(OrderStatus.fromCode(order.get().status()));
            return new SeckillResultResponse(result, order.get().orderNo(), null,
                    System.currentTimeMillis());
        }
        return new SeckillResultResponse(SeckillStateStatus.FAILED.name(), null, "NO_RECORD",
                System.currentTimeMillis());
    }

    /**
     * 只按 state.orderNo 查订单，走 uk_order_no；FAILED/无 orderNo 的 state 不查 DB。
     * 这样终态轮询和重复下单都只是一次唯一索引点查，也不会拿到历史订单。
     */
    private Optional<SeckillOrder> findOrderForState(StateSnapshot state) {
        if (state.orderNo() == null || state.orderNo().isBlank()) {
            return Optional.empty();
        }
        try {
            return orderRepository.findByOrderNo(state.orderNo());
        } catch (RuntimeException e) {
            log.warn("read order for terminal state failed. orderNo={}", state.orderNo(), e);
            return Optional.empty();
        }
    }

    /**
     * 按 DB 订单状态尽力修复 Redis 终态；失败只记录日志，DB 仍是最终事实。
     */
    private void repairTerminalState(long activityId, long skuId, long userId,
                                     String targetState, SeckillOrder order) {
        try {
            if (SeckillStateStatus.CANCELLED.name().equals(targetState)) {
                luaExecutor.markCancelled(activityId, skuId, userId, order.attemptId(),
                        order.orderNo());
            } else if (SeckillStateStatus.REFUNDED.name().equals(targetState)) {
                luaExecutor.markRefunded(activityId, skuId, userId, order.attemptId(),
                        order.orderNo());
            }
        } catch (RuntimeException e) {
            log.warn("repair terminal state from DB failed. activityId={}, skuId={}, userId={}, "
                    + "orderNo={}, targetState={}", activityId, skuId, userId, order.orderNo(),
                    targetState, e);
        }
    }

    private static String statusName(OrderStatus status) {
        return switch (status) {
            case CANCELLED -> SeckillStateStatus.CANCELLED.name();
            case REFUNDED -> SeckillStateStatus.REFUNDED.name();
            default -> SeckillStateStatus.SUCCESS.name();
        };
    }

    /**
     * 读修复：PENDING 超时后按 DB 事实判断，有活跃订单则直接返回成功并补齐 Redis 终态。
     */
    private Optional<SeckillOrder> tryRepairPending(long userId, long activityId, long skuId,
                                                    StateSnapshot snapshot) {
        long now = System.currentTimeMillis();
        Optional<Long> pendingSince = stateStore.pendingScore(activityId, skuId, userId, snapshot.attempt());
        boolean timedOut = pendingSince.isEmpty()
                || now - pendingSince.get() >= properties.getPending().getTimeoutMillis();
        if (!timedOut) {
            return Optional.empty();
        }

        Optional<SeckillOrder> active = orderRepository.findByActivitySkuUser(activityId, skuId, userId);
        if (active.isEmpty()) {
            return Optional.empty();
        }
        if (snapshot.attempt() != null) {
            try {
                boolean ok = convergePendingToOrder(activityId, skuId, userId,
                        snapshot.attempt(), active.get());
                if (!ok) {
                    log.warn("read repair skipped, state changed. activityId={}, skuId={}, userId={}, attempt={}",
                            activityId, skuId, userId, snapshot.attempt());
                }
            } catch (RuntimeException e) {
                log.warn("read repair failed to write state. activityId={}, skuId={}, userId={}, attempt={}",
                        activityId, skuId, userId, snapshot.attempt(), e);
            }
        }
        return active;
    }

    /**
     * state 里的 PENDING attempt 与活跃订单不一致时，说明 state 丢失后用户又发起过新预占：
     * 新预占是多余的，必须释放，最终状态以旧订单为准。
     */
    private boolean convergePendingToOrder(long activityId, long skuId, long userId,
                                           String attempt, SeckillOrder order) {
        if (attempt == null || attempt.isBlank()) {
            // 兼容旧值 PENDING（没有 attempt）：无法归属到本 attempt，交给 DB 兜底
            return false;
        }
        if (attempt.equals(order.attemptId())) {
            return luaExecutor.markSuccess(activityId, skuId, userId, attempt, order.orderNo());
        }
        return luaExecutor.supersede(activityId, skuId, userId, attempt,
                "SUCCESS:" + order.orderNo());
    }

    /**
     * PENDING 时只读 DB attempt 收敛终态；不创建 attempt，不重投消息。
     */
    private Optional<AttemptOutcome> resolveAttempt(long activityId, long skuId, long userId,
                                                    String attemptId) {
        if (attemptId == null || attemptId.isBlank()) {
            return Optional.empty();
        }
        Optional<SeckillAttempt> attemptOpt;
        try {
            attemptOpt = attemptClaimService.find(attemptId);
        } catch (RuntimeException e) {
            log.warn("read attempt failed, keep PENDING. attempt={}", attemptId, e);
            return Optional.empty();
        }
        if (attemptOpt.isEmpty()) {
            return Optional.empty();
        }
        SeckillAttempt attempt = attemptOpt.get();
        if (attempt.status() == SeckillAttempt.STATUS_FAILED) {
            // FAILED 只代表该 attempt 失败；若用户已有活跃订单，必须以订单为准，
            // 不能无条件 markFailed 回补库存（否则会把活跃订单占用的库存加回去）。
            Optional<SeckillOrder> active = orderRepository.findByActivitySkuUser(activityId, skuId, userId);
            if (active.isPresent()) {
                try {
                    convergePendingToOrder(activityId, skuId, userId, attemptId, active.get());
                } catch (RuntimeException e) {
                    log.warn("repair active order state failed. attempt={}, orderNo={}",
                            attemptId, active.get().orderNo(), e);
                }
                return Optional.of(new AttemptOutcome(SeckillStateStatus.SUCCESS.name(),
                        active.get().orderNo(), null));
            }
            try {
                luaExecutor.markFailed(activityId, skuId, userId, attemptId);
            } catch (RuntimeException e) {
                log.warn("repair FAILED state failed. attempt={}", attemptId, e);
            }
            return Optional.of(new AttemptOutcome(SeckillStateStatus.FAILED.name(), null,
                    "FAILED"));
        }
        if (attempt.status() != SeckillAttempt.STATUS_ORDERED) {
            return Optional.empty();
        }

        Optional<SeckillOrder> orderOpt = orderRepository.findByOrderNo(attempt.orderNo());
        if (orderOpt.isEmpty()) {
            log.warn("attempt ORDERED but order missing. attempt={}, orderNo={}",
                    attemptId, attempt.orderNo());
            return Optional.empty();
        }
        SeckillOrder order = orderOpt.get();
        OrderStatus status = OrderStatus.fromCode(order.status());
        String result;
        try {
            switch (status) {
                case CANCELLED -> {
                    luaExecutor.markCancelled(activityId, skuId, userId, attemptId, order.orderNo());
                    result = SeckillStateStatus.CANCELLED.name();
                }
                case REFUNDED -> {
                    luaExecutor.markRefunded(activityId, skuId, userId, attemptId, order.orderNo());
                    result = SeckillStateStatus.REFUNDED.name();
                }
                default -> {
                    luaExecutor.markSuccess(activityId, skuId, userId, attemptId, order.orderNo());
                    result = SeckillStateStatus.SUCCESS.name();
                }
            }
        } catch (RuntimeException e) {
            log.warn("repair attempt state failed. attempt={}, orderNo={}, status={}",
                    attemptId, order.orderNo(), status, e);
            result = status == OrderStatus.CANCELLED
                    ? SeckillStateStatus.CANCELLED.name()
                    : status == OrderStatus.REFUNDED
                            ? SeckillStateStatus.REFUNDED.name()
                            : SeckillStateStatus.SUCCESS.name();
        }
        return Optional.of(new AttemptOutcome(result, order.orderNo(), null));
    }

    private record AttemptOutcome(String status, String orderNo, String failReason) {
    }

    private long stateTtlSeconds(SeckillActivityGuard.ActivityWindow window, long now) {
        long remaining = Math.max(0, window.endMillis() - now) / 1000L;
        long retention = properties.getState().getRetentionHours() * 3600L;
        return Math.max(60, remaining + retention);
    }

    private CreateSeckillOrderResponse toResponse(StateSnapshot state) {
        return new CreateSeckillOrderResponse(state.status().name(), state.orderNo(),
                state.status() == SeckillStateStatus.FAILED ? "FAILED" : null);
    }

    private SeckillResultResponse toResult(StateSnapshot state) {
        return new SeckillResultResponse(state.status().name(), state.orderNo(),
                state.status() == SeckillStateStatus.FAILED ? "FAILED" : null,
                System.currentTimeMillis());
    }
}
