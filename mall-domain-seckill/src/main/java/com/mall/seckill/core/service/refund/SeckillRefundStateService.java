package com.mall.seckill.core.service.refund;

import com.mall.common.error.BizException;
import com.mall.common.error.ErrorCode;
import com.mall.seckill.api.enums.OrderStatus;
import com.mall.seckill.api.port.SeckillRefundStatePort;
import com.mall.seckill.core.entity.SeckillOrder;
import com.mall.seckill.core.entity.SeckillRefundTask;
import com.mall.infra.properties.PaymentProperties;
import com.mall.seckill.core.redis.RedisDistributedLock;
import com.mall.seckill.core.redis.SeckillKeyBuilder;
import com.mall.seckill.core.redis.SeckillLuaExecutor;
import com.mall.seckill.core.repository.SeckillOrderRepository;
import com.mall.seckill.core.repository.SeckillRefundTaskRepository;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * 秒杀退款 Redis 终态：
 * - 退款 DB 事务内只落 seckill_refund_task；
 * - 事务提交后尝试把 state 改成 REFUNDED；
 * - 失败由 Job 重试，绝不回补秒杀 stock。
 */
@Service
public class SeckillRefundStateService implements SeckillRefundStatePort {

    private static final Logger log = LoggerFactory.getLogger(SeckillRefundStateService.class);

    private final SeckillRefundTaskRepository taskRepository;
    private final SeckillOrderRepository orderRepository;
    private final SeckillLuaExecutor luaExecutor;
    private final SeckillKeyBuilder keys;
    private final RedisDistributedLock lock;
    private final PaymentProperties properties;
    private final MeterRegistry meterRegistry;
    private final Executor executor;
    private final ExecutorService ownedExecutor;

    @Autowired
    public SeckillRefundStateService(SeckillRefundTaskRepository taskRepository,
                                     SeckillOrderRepository orderRepository,
                                     SeckillLuaExecutor luaExecutor,
                                     SeckillKeyBuilder keys,
                                     RedisDistributedLock lock,
                                     PaymentProperties properties,
                                     MeterRegistry meterRegistry) {
        this(taskRepository, orderRepository, luaExecutor, keys, lock, properties,
                meterRegistry, defaultExecutor());
    }

    SeckillRefundStateService(SeckillRefundTaskRepository taskRepository,
                              SeckillOrderRepository orderRepository,
                              SeckillLuaExecutor luaExecutor,
                              SeckillKeyBuilder keys,
                              RedisDistributedLock lock,
                              PaymentProperties properties,
                              MeterRegistry meterRegistry,
                              Executor executor) {
        this.taskRepository = taskRepository;
        this.orderRepository = orderRepository;
        this.luaExecutor = luaExecutor;
        this.keys = keys;
        this.lock = lock;
        this.properties = properties;
        this.meterRegistry = meterRegistry;
        this.executor = executor;
        this.ownedExecutor = executor instanceof ExecutorService service ? service : null;
    }

    /**
     * 按 refundNo 幂等登记任务；可在退款本地事务内或 outbox relay 事务外调用。
     * 任务落库后，事务提交后再尝试改 Redis，失败由 Job 重试。
     */
    public void schedule(String refundNo, String orderNo) {
        SeckillRefundTask existing = taskRepository.findByRefundNo(refundNo).orElse(null);
        if (existing != null) {
            handleExistingTask(existing, orderNo);
            return;
        }
        SeckillOrder order = orderRepository.findByOrderNo(orderNo)
                .orElseThrow(() -> new IllegalStateException("seckill order missing: " + orderNo));
        int inserted = taskRepository.insertIgnore(refundNo, orderNo, order.attemptId(),
                order.activityId(), order.skuId(), order.userId());
        if (inserted == 0) {
            SeckillRefundTask raced = taskRepository.findByRefundNo(refundNo)
                    .orElseThrow(() -> new IllegalStateException(
                            "refund task missing after duplicate insert: " + refundNo));
            handleExistingTask(raced, orderNo);
            return;
        }
        enqueueAfterCommit(refundNo);
    }

    private void handleExistingTask(SeckillRefundTask existing, String orderNo) {
        if (!existing.orderNo().equals(orderNo)) {
            throw new BizException(ErrorCode.IDEMPOTENCY_CONFLICT,
                    "refundNo 已绑定其他订单: " + existing.refundNo());
        }
        if (existing.status() == 0) {
            enqueueAfterCommit(existing.refundNo());
        }
    }

    private void enqueueAfterCommit(String refundNo) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    enqueue(refundNo);
                }
            });
        } else {
            enqueue(refundNo);
        }
    }

    /**
     * 独立线程执行，避免复用退款事务绑定连接导致状态更新不提交。
     * 入队失败不影响退款事务，Job 会从 seckill_refund_task 重试。
     */
    private void enqueue(String refundNo) {
        try {
            executor.execute(() -> applyQuietly(refundNo));
        } catch (RejectedExecutionException e) {
            log.error("seckill refund state enqueue rejected, job will retry. refundNo={}",
                    refundNo, e);
        }
    }

    public int processPending(int limit) {
        List<SeckillRefundTask> tasks = taskRepository.findProcessing(limit);
        int success = 0;
        for (SeckillRefundTask task : tasks) {
            try {
                if (apply(task.refundNo(), false)) {
                    success++;
                }
            } catch (RuntimeException e) {
                // 单条任务异常不影响同批其它任务，下一轮继续重试
                log.warn("process seckill refund task failed, retry next round. refundNo={}",
                        task.refundNo(), e);
            }
        }
        return success;
    }

    /**
     * 死信兜底：只重试 Redis/锁等瞬时原因导致的死信；Redis 恢复后仍可收敛。
     */
    public int retryDead(int limit) {
        List<SeckillRefundTask> tasks = taskRepository.findDeadRetryable(limit);
        int success = 0;
        for (SeckillRefundTask task : tasks) {
            try {
                if (apply(task.refundNo(), true)) {
                    success++;
                }
            } catch (RuntimeException e) {
                log.warn("retry dead seckill refund task failed. refundNo={}", task.refundNo(), e);
            }
        }
        return success;
    }

    private void applyQuietly(String refundNo) {
        try {
            apply(refundNo, false);
        } catch (RuntimeException e) {
            log.warn("apply seckill refund state after commit failed, job will retry. refundNo={}",
                    refundNo, e);
        }
    }

    public boolean apply(String refundNo) {
        return apply(refundNo, false);
    }

    private boolean apply(String refundNo, boolean allowDead) {
        SeckillRefundTask task = taskRepository.findByRefundNo(refundNo).orElse(null);
        if (task == null) {
            return false;
        }
        if (task.status() == 1) {
            return true;
        }
        if (task.status() == 2 && !allowDead) {
            return false;
        }
        if (task.status() != 0 && task.status() != 2) {
            return false;
        }

        SeckillOrder order = orderRepository.findByOrderNo(task.orderNo()).orElse(null);
        if (order == null || order.status() != OrderStatus.REFUNDED.getCode()) {
            String reason = order == null ? "ORDER_NOT_FOUND" : "ORDER_NOT_REFUNDED";
            if (allowDead) {
                taskRepository.markDeadReason(refundNo, "DEAD_PERMANENT: " + reason);
                record("dead_permanent");
            } else {
                taskRepository.markFailed(refundNo, reason);
                record("dead");
            }
            return false;
        }

        String lockKey = keys.lockKey(task.activityId(), task.skuId(), task.userId());
        String lockToken = UUID.randomUUID().toString();
        if (!lock.tryLock(lockKey, lockToken)) {
            if (!allowDead) {
                retryOrFail(task, "LOCK_BUSY");
            } else {
                taskRepository.markDeadReason(refundNo, "LOCK_BUSY");
                record("dead_retry_failed");
            }
            return false;
        }
        try {
            boolean ok = luaExecutor.markRefunded(task.activityId(), task.skuId(), task.userId(),
                    task.attemptId(), task.orderNo());
            if (!ok) {
                if (!allowDead) {
                    retryOrFail(task, "STATE_NOT_REFUNDABLE");
                } else {
                    taskRepository.markDeadReason(refundNo, "DEAD_PERMANENT: STATE_NOT_REFUNDABLE");
                    record("dead_permanent");
                }
                return false;
            }
        } catch (RuntimeException e) {
            if (!allowDead) {
                retryOrFail(task, "REDIS_ERROR: " + e.getMessage());
            } else {
                taskRepository.markDeadReason(refundNo, "REDIS_ERROR: " + e.getMessage());
                record("dead_retry_failed");
            }
            return false;
        } finally {
            lock.unlock(lockKey, lockToken);
        }

        // Redis 已经是 REFUNDED，即使这里失败，下一轮重放也是幂等的
        try {
            taskRepository.markSuccess(refundNo);
            record("success");
            return true;
        } catch (RuntimeException e) {
            log.error("seckill refund state applied but task not marked success, retry next round. "
                    + "refundNo={}", refundNo, e);
            record("mark_success_failed");
            return false;
        }
    }

    private void retryOrFail(SeckillRefundTask task, String reason) {
        int attempts = task.attemptCount() + 1;
        int max = Math.max(1, properties.getRefundStateMaxAttempts());
        if (attempts >= max) {
            taskRepository.markFailed(task.refundNo(), reason);
            record("dead");
            log.error("seckill refund state task dead. refundNo={}, reason={}",
                    task.refundNo(), reason);
            return;
        }
        long backoffSeconds = Math.max(1, properties.getRefundStateBackoffSeconds())
                * attempts;
        taskRepository.incrementAttempt(task.refundNo(),
                LocalDateTime.now().plusSeconds(backoffSeconds), reason);
        record("retry");
        log.warn("seckill refund state retry in {}s. refundNo={}, reason={}",
                backoffSeconds, task.refundNo(), reason);
    }

    private void record(String result) {
        meterRegistry.counter("seckill_refund_state_total", "result", result).increment();
    }

    private static ExecutorService defaultExecutor() {
        return new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(1000),
                runnable -> {
                    Thread thread = new Thread(runnable, "seckill-refund-state");
                    thread.setDaemon(true);
                    return thread;
                });
    }

    @PreDestroy
    public void shutdown() {
        if (ownedExecutor == null) {
            return;
        }
        ownedExecutor.shutdown();
        try {
            if (!ownedExecutor.awaitTermination(3, TimeUnit.SECONDS)) {
                ownedExecutor.shutdownNow();
            }
        } catch (InterruptedException e) {
            ownedExecutor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
