package com.mall.seckill.core.service;

import com.mall.common.error.BizException;
import com.mall.common.error.ErrorCode;
import com.mall.seckill.api.dto.CreateSeckillOrderRequest;
import com.mall.seckill.api.dto.CreateSeckillOrderResponse;
import com.mall.seckill.api.dto.SeckillResultResponse;
import com.mall.seckill.api.enums.OrderStatus;
import com.mall.seckill.core.entity.SeckillOrder;
import com.mall.seckill.core.mq.SeckillMessagePublisher;
import com.mall.seckill.core.mq.SeckillOrderMessage;
import com.mall.seckill.core.properties.SeckillProperties;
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
 * 幂等键 = (activityId, skuId, userId)，服务端生成 attempt；ACK 超时不回滚，保持 PENDING 由补偿重投。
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

    public SeckillOrderApplicationService(SeckillTokenService tokenService,
                                          SeckillActivityGuard activityGuard,
                                          SeckillStateStore stateStore,
                                          SeckillLuaExecutor luaExecutor,
                                          SeckillMessagePublisher publisher,
                                          SeckillOrderRepository orderRepository,
                                          SeckillProperties properties) {
        this.tokenService = tokenService;
        this.activityGuard = activityGuard;
        this.stateStore = stateStore;
        this.luaExecutor = luaExecutor;
        this.publisher = publisher;
        this.orderRepository = orderRepository;
        this.properties = properties;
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
                // 方案 A：发送结果未知时不回滚。状态保持 PENDING，由 pending 补偿任务重投。
                // 若消息实际已投递，消费者会正常建单；若未投递，补偿会补发。重复消息由 attempt/唯一键幂等。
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
                }
                return toResult(snapshot);
            }
        } catch (RuntimeException e) {
            log.warn("read seckill state failed, fallback to DB. activityId={}, skuId={}, userId={}",
                    activityId, skuId, userId, e);
        }

        Optional<SeckillOrder> order = orderRepository.findLatestByActivitySkuUser(activityId, skuId, userId);
        if (order.isPresent()) {
            OrderStatus status = OrderStatus.fromCode(order.get().status());
            String result = switch (status) {
                case CANCELLED -> SeckillStateStatus.CANCELLED.name();
                case REFUNDED -> SeckillStateStatus.REFUNDED.name();
                default -> SeckillStateStatus.SUCCESS.name();
            };
            return new SeckillResultResponse(result, order.get().orderNo(), null,
                    System.currentTimeMillis());
        }
        return new SeckillResultResponse(SeckillStateStatus.FAILED.name(), null, "NO_RECORD",
                System.currentTimeMillis());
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
                boolean ok = luaExecutor.markSuccess(activityId, skuId, userId,
                        snapshot.attempt(), active.get().orderNo());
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
