package com.mall.seckill.admin;

import com.mall.common.error.BizException;
import com.mall.common.error.ErrorCode;
import com.mall.seckill.api.dto.ActivityCreateRequest;
import com.mall.seckill.api.dto.ActivityCreateResponse;
import com.mall.seckill.api.dto.ActivityCreationResponse;
import com.mall.seckill.api.dto.SkuItem;
import com.mall.seckill.api.enums.ActivityCreateStatus;
import com.mall.seckill.core.entity.SeckillActivityCreation;
import com.mall.seckill.core.entity.SeckillSku;
import com.mall.seckill.core.redis.RedisDistributedLock;
import com.mall.seckill.core.redis.SeckillKeyBuilder;
import com.mall.seckill.core.repository.SeckillActivityRepository;
import com.mall.seckill.core.repository.SeckillSkuRepository;
import com.mall.trade.api.dto.SeckillStockReserveCommand;
import com.mall.trade.api.dto.SeckillStockReserveItem;
import com.mall.trade.api.port.InventoryAllocationPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import lombok.RequiredArgsConstructor;

/**
 * 管理端活动创建编排（人工补偿版本）。
 *
 * <p>本类不做事务：Tx1（草稿活动+SKU）与 Tx2（激活+库存）由
 * {@link SeckillActivityCreateTxService} 分两个本地事务提交，trade 划拨走端口幂等事务。
 * 任一步失败只落 create_status=2（需人工处理），不自动回滚/重试；由管理端
 * retry-create / abort-create 人工决策。</p>
 *
 * <p>Redis 锁只用于防重复创建，不承担跨库原子性；唯一键 request_id 与
 * trade 预约墓碑才是最终正确性保证。</p>
 */
@Service
@RequiredArgsConstructor
public class SeckillActivityAdminService {

    private static final Logger log = LoggerFactory.getLogger(SeckillActivityAdminService.class);
    private static final int MAX_LIST_LIMIT = 200;

    private final SeckillActivityRepository activityRepository;
    private final SeckillSkuRepository skuRepository;
    private final SeckillActivityCreateTxService createTxService;
    private final InventoryAllocationPort inventoryAllocationPort;
    private final SeckillStockRecycleService stockRecycleService;
    private final RedisDistributedLock distributedLock;
    private final SeckillKeyBuilder keys;

    public ActivityCreateResponse create(ActivityCreateRequest request) {
        return create(request, null);
    }

    public ActivityCreateResponse create(ActivityCreateRequest request, Long operator) {
        ValidatedCreate validated = validateAndSort(request);
        String requestId = validated.requestId();
        String lockKey = keys.activityCreateLockKey(requestId);
        String lockToken = UUID.randomUUID().toString();
        if (!tryLock(lockKey, lockToken)) {
            throw new BizException(ErrorCode.CONCURRENT_CONFLICT, "活动创建正在进行中，请稍后重试");
        }
        try {
            return createUnderLock(request, requestId, validated.orderedSkus(), operator);
        } finally {
            distributedLock.unlock(lockKey, lockToken);
        }
    }

    public ActivityCreateResponse retryCreate(long activityId, Long operator) {
        SeckillActivityCreation initial = requireCreation(activityId);
        String lockKey = lockKeyFor(initial);
        String lockToken = UUID.randomUUID().toString();
        if (!tryLock(lockKey, lockToken)) {
            throw new BizException(ErrorCode.CONCURRENT_CONFLICT, "活动创建正在进行中，请稍后重试");
        }
        try {
            SeckillActivityCreation creation = requireCreation(activityId);
            ActivityCreateStatus status = ActivityCreateStatus.fromCode(creation.createStatus());
            if (status == ActivityCreateStatus.ACTIVE || status == ActivityCreateStatus.ABORTED
                    || status == ActivityCreateStatus.ABORTING) {
                return responseFor(creation);
            }
            if (creation.status() != 0
                    || (status != ActivityCreateStatus.CREATING
                    && status != ActivityCreateStatus.MANUAL_REVIEW)) {
                throw new BizException(ErrorCode.ORDER_STATUS_ILLEGAL, "活动当前状态不允许重试创建");
            }
            if (creation.endTime() == null || !creation.endTime().isAfter(LocalDateTime.now())) {
                throw new BizException(ErrorCode.ACTIVITY_NOT_OPEN,
                        "活动已结束，不能重试创建，请中止创建");
            }
            List<SeckillSku> stored = skuRepository.findByActivityId(activityId);
            if (stored.isEmpty()) {
                throw new BizException(ErrorCode.PARAM_ERROR, "活动缺少 SKU 配置，请中止创建");
            }
            List<SeckillStockReserveItem> items = stored.stream()
                    .sorted(Comparator.comparingLong(SeckillSku::skuId))
                    .map(sku -> new SeckillStockReserveItem(sku.skuId(), sku.totalStock()))
                    .toList();
            return reserveAndActivate(activityId, items, operator);
        } finally {
            distributedLock.unlock(lockKey, lockToken);
        }
    }

    public void abortCreate(long activityId, Long operator) {
        SeckillActivityCreation initial = requireCreation(activityId);
        String lockKey = lockKeyFor(initial);
        String lockToken = UUID.randomUUID().toString();
        if (!tryLock(lockKey, lockToken)) {
            throw new BizException(ErrorCode.CONCURRENT_CONFLICT, "活动创建正在进行中，请稍后重试");
        }
        try {
            SeckillActivityCreation creation = requireCreation(activityId);
            ActivityCreateStatus status = ActivityCreateStatus.fromCode(creation.createStatus());
            if (creation.status() == 4 && status == ActivityCreateStatus.ABORTED) {
                return;
            }
            if (status == ActivityCreateStatus.ABORTING) {
                if (creation.status() != 4) {
                    throw new BizException(ErrorCode.CONCURRENT_CONFLICT, "活动状态异常，请刷新后重试");
                }
                // 上次中止释放失败，继续幂等释放
            } else if (status == ActivityCreateStatus.CREATING
                    || status == ActivityCreateStatus.MANUAL_REVIEW) {
                if (creation.status() != 0) {
                    throw new BizException(ErrorCode.ORDER_STATUS_ILLEGAL,
                            "活动当前状态不能中止创建");
                }
                // 先把活动置为 ABORTING(隐藏且禁止激活)，再释放 trade 库存，
                // 防止原创建线程/并发 retry 在释放后把活动激活。
                int marked = createTxService.markAborting(activityId, operator);
                if (marked == 0) {
                    SeckillActivityCreation current = requireCreation(activityId);
                    ActivityCreateStatus currentStatus =
                            ActivityCreateStatus.fromCode(current.createStatus());
                    if (current.status() == 4 && currentStatus == ActivityCreateStatus.ABORTED) {
                        return;
                    }
                    if (currentStatus != ActivityCreateStatus.ABORTING) {
                        throw new BizException(ErrorCode.ORDER_STATUS_ILLEGAL,
                                "活动已激活，不能中止创建，请走取消接口");
                    }
                }
            } else {
                throw new BizException(ErrorCode.ORDER_STATUS_ILLEGAL,
                        "活动已激活，不能中止创建，请走取消接口");
            }
            try {
                inventoryAllocationPort.abortSeckillReservation(activityId);
            } catch (RuntimeException e) {
                String error = describe(e);
                log.warn("abort activity creation reservation failed. activityId={}", activityId, e);
                try {
                    createTxService.markAbortFailed(activityId, error, operator);
                } catch (RuntimeException markError) {
                    log.error("failed to record abort failure. activityId={}", activityId, markError);
                }
                if (e instanceof BizException bizException) {
                    throw bizException;
                }
                throw new BizException(ErrorCode.SYSTEM_BUSY, "中止创建失败: " + error);
            }
            int rows = createTxService.markAborted(activityId, "活动创建已人工中止", operator);
            if (rows == 0) {
                SeckillActivityCreation current = requireCreation(activityId);
                if (current.status() == 4
                        && ActivityCreateStatus.fromCode(current.createStatus())
                        == ActivityCreateStatus.ABORTED) {
                    return;
                }
                throw new BizException(ErrorCode.CONCURRENT_CONFLICT, "活动状态已变化，请刷新后重试");
            }
        } finally {
            distributedLock.unlock(lockKey, lockToken);
        }
    }

    public List<ActivityCreationResponse> listCreations(String createStatus, int limit) {
        int safeLimit = Math.min(Math.max(1, limit), MAX_LIST_LIMIT);
        List<ActivityCreateStatus> statuses;
        if (createStatus == null || createStatus.isBlank()
                || "ATTENTION".equalsIgnoreCase(createStatus.trim())) {
            statuses = List.of(ActivityCreateStatus.MANUAL_REVIEW,
                    ActivityCreateStatus.ABORTING);
        } else {
            statuses = List.of(ActivityCreateStatus.parse(createStatus));
        }
        return statuses.stream()
                .flatMap(status -> activityRepository
                        .findCreationsByCreateStatus(status.code(), safeLimit).stream())
                .sorted(Comparator.comparingLong(SeckillActivityCreation::id))
                .limit(safeLimit)
                .map(SeckillActivityAdminService::toResponse)
                .toList();
    }

    public ActivityCreationResponse getCreationByRequestId(String requestId) {
        String key = requestId == null ? null : requestId.trim();
        if (key == null || key.isEmpty()) {
            throw new BizException(ErrorCode.PARAM_ERROR, "requestId 不能为空");
        }
        SeckillActivityCreation creation = activityRepository.findCreationByRequestId(key)
                .orElseThrow(() -> new BizException(ErrorCode.RESOURCE_NOT_FOUND, "活动创建请求不存在"));
        return toResponse(creation);
    }

    /**
     * 取消活动并立即释放剩余秒杀库存；草稿/人工失败状态不允许走取消接口。
     */
    public void cancel(long activityId) {
        SeckillActivityCreation creation = requireCreation(activityId);
        if (creation.status() == 0
                || creation.createStatus() != ActivityCreateStatus.ACTIVE.code()) {
            throw new BizException(ErrorCode.ORDER_STATUS_ILLEGAL,
                    "活动尚未激活，不能取消；请使用 abort-create 中止创建");
        }
        stockRecycleService.cancel(activityId);
    }

    private ActivityCreateResponse createUnderLock(ActivityCreateRequest request, String requestId,
                                                   List<SkuItem> orderedSkus, Long operator) {
        Optional<SeckillActivityCreation> existingOpt =
                activityRepository.findCreationByRequestId(requestId);
        if (existingOpt.isPresent()) {
            return replayExisting(existingOpt.get(), request, orderedSkus);
        }

        long activityId;
        try {
            activityId = createTxService.createDraft(request, requestId, operator);
        } catch (DuplicateKeyException e) {
            SeckillActivityCreation raced = activityRepository.findCreationByRequestId(requestId)
                    .orElseThrow(() -> new BizException(ErrorCode.SYSTEM_BUSY,
                            "活动创建冲突，请重试"));
            return replayExisting(raced, request, orderedSkus);
        }
        List<SeckillStockReserveItem> items = orderedSkus.stream()
                .map(item -> new SeckillStockReserveItem(item.skuId(), item.stock()))
                .toList();
        return reserveAndActivate(activityId, items, operator);
    }

    private ActivityCreateResponse replayExisting(SeckillActivityCreation existing,
                                                  ActivityCreateRequest request,
                                                  List<SkuItem> orderedSkus) {
        if (!payloadMatches(existing, request, orderedSkus)) {
            throw new BizException(ErrorCode.IDEMPOTENCY_CONFLICT, "活动创建请求与原请求不一致");
        }
        return responseFor(existing);
    }

    private ActivityCreateResponse reserveAndActivate(long activityId,
                                                      List<SeckillStockReserveItem> items,
                                                      Long operator) {
        try {
            inventoryAllocationPort.reserveForSeckill(
                    new SeckillStockReserveCommand(activityId, items));
        } catch (RuntimeException e) {
            return failManual(activityId, "RESERVE", e, operator);
        }
        try {
            boolean activated = createTxService.activate(activityId, operator);
            if (!activated) {
                SeckillActivityCreation current = requireCreation(activityId);
                return responseFor(current);
            }
            return new ActivityCreateResponse(activityId,
                    ActivityCreateStatus.ACTIVE.name(), null, 1);
        } catch (RuntimeException e) {
            return failManual(activityId, "ACTIVATE", e, operator);
        }
    }

    private ActivityCreateResponse failManual(long activityId, String failedStep,
                                              RuntimeException error, Long operator) {
        String message = describe(error);
        log.warn("activity creation failed, requires manual review. activityId={}, step={}, error={}",
                activityId, failedStep, message, error);
        try {
            createTxService.markManual(activityId, failedStep, message, operator);
        } catch (RuntimeException markError) {
            log.error("failed to mark activity creation MANUAL_REVIEW. activityId={}",
                    activityId, markError);
        }
        SeckillActivityCreation current = activityRepository.findCreationById(activityId)
                .orElse(null);
        if (current != null) {
            ActivityCreateStatus currentStatus =
                    ActivityCreateStatus.fromCode(current.createStatus());
            if (currentStatus == ActivityCreateStatus.ACTIVE
                    || currentStatus == ActivityCreateStatus.ABORTED
                    || currentStatus == ActivityCreateStatus.ABORTING) {
                return responseFor(current);
            }
        }
        return new ActivityCreateResponse(activityId,
                ActivityCreateStatus.MANUAL_REVIEW.name(), message, 0);
    }

    private boolean payloadMatches(SeckillActivityCreation existing,
                                   ActivityCreateRequest request,
                                   List<SkuItem> orderedSkus) {
        if (!existing.name().equals(request.name())
                || !sameMillis(existing.startTime(), request.startTime())
                || !sameMillis(existing.endTime(), request.endTime())) {
            return false;
        }
        List<SeckillSku> stored = skuRepository.findByActivityId(existing.id());
        if (stored.size() != orderedSkus.size()) {
            return false;
        }
        Map<Long, SeckillSku> storedBySku = stored.stream()
                .collect(Collectors.toMap(SeckillSku::skuId, Function.identity()));
        for (SkuItem item : orderedSkus) {
            SeckillSku sku = storedBySku.get(item.skuId());
            if (sku == null
                    || sku.totalStock() != item.stock()
                    || sku.seckillPrice().compareTo(item.price()) != 0) {
                return false;
            }
        }
        return true;
    }

    private static boolean sameMillis(LocalDateTime left, LocalDateTime right) {
        if (left == null || right == null) {
            return left == right;
        }
        return left.truncatedTo(java.time.temporal.ChronoUnit.MILLIS)
                .equals(right.truncatedTo(java.time.temporal.ChronoUnit.MILLIS));
    }

    private SeckillActivityCreation requireCreation(long activityId) {
        return activityRepository.findCreationById(activityId)
                .orElseThrow(() -> new BizException(ErrorCode.ACTIVITY_NOT_FOUND, "活动不存在"));
    }

    private String lockKeyFor(SeckillActivityCreation creation) {
        if (creation.requestId() != null && !creation.requestId().isBlank()) {
            return keys.activityCreateLockKey(creation.requestId());
        }
        return keys.activityCreateLockKey("activity:" + creation.id());
    }

    private boolean tryLock(String key, String token) {
        try {
            return distributedLock.tryLock(key, token);
        } catch (RuntimeException e) {
            log.error("activity create lock unavailable. key={}", key, e);
            throw new BizException(ErrorCode.SYSTEM_BUSY, "活动创建锁暂不可用，请稍后重试");
        }
    }

    private static ActivityCreateResponse responseFor(SeckillActivityCreation creation) {
        ActivityCreateStatus status = ActivityCreateStatus.fromCode(creation.createStatus());
        return new ActivityCreateResponse(creation.id(), displayCreateStatus(creation),
                creation.lastError(), creation.status());
    }

    /**
     * 已成功创建但后续被取消的活动，对创建重放不能继续报告 ACTIVE。
     */
    private static String displayCreateStatus(SeckillActivityCreation creation) {
        ActivityCreateStatus status = ActivityCreateStatus.fromCode(creation.createStatus());
        if (status == ActivityCreateStatus.ACTIVE && creation.status() == 4) {
            return "CANCELLED";
        }
        return status.name();
    }

    private static ActivityCreationResponse toResponse(SeckillActivityCreation creation) {
        ActivityCreateStatus status = ActivityCreateStatus.fromCode(creation.createStatus());
        return new ActivityCreationResponse(
                creation.id(),
                creation.requestId(),
                creation.name(),
                creation.startTime(),
                creation.endTime(),
                creation.status(),
                creation.createStatus(),
                displayCreateStatus(creation),
                creation.allocated(),
                creation.lastError(),
                creation.failedStep(),
                creation.failedAt(),
                creation.createdBy(),
                creation.lastOperator(),
                creation.lastOperation(),
                creation.lastOperationAt(),
                creation.createdAt());
    }

    private static String describe(Throwable error) {
        if (error instanceof BizException bizException) {
            return bizException.getErrorCode().getCode() + ":" + bizException.getMessage();
        }
        String message = error.getMessage();
        return error.getClass().getSimpleName() + (message == null ? "" : ": " + message);
    }

    private static ValidatedCreate validateAndSort(ActivityCreateRequest request) {
        if (request == null) {
            throw new BizException(ErrorCode.PARAM_ERROR, "创建请求不能为空");
        }
        if (request.name() == null || request.name().isBlank()) {
            throw new BizException(ErrorCode.PARAM_ERROR, "活动名称不能为空");
        }
        if (request.startTime() == null || request.endTime() == null
                || !request.startTime().isBefore(request.endTime())) {
            throw new BizException(ErrorCode.PARAM_ERROR, "开始时间必须早于结束时间");
        }
        if (request.skus() == null || request.skus().isEmpty()) {
            throw new BizException(ErrorCode.PARAM_ERROR, "至少配置一个 SKU");
        }
        String requestId = request.clientRequestId() == null
                ? null : request.clientRequestId().trim();
        if (requestId == null || requestId.isEmpty()) {
            throw new BizException(ErrorCode.PARAM_ERROR, "clientRequestId 不能为空");
        }
        if (requestId.length() > 64) {
            throw new BizException(ErrorCode.PARAM_ERROR, "clientRequestId 不能超过 64 个字符");
        }
        Set<Long> seen = new HashSet<>();
        List<SkuItem> ordered = new ArrayList<>();
        for (SkuItem item : request.skus()) {
            if (item == null || item.skuId() == null || item.skuId() <= 0
                    || !seen.add(item.skuId())) {
                throw new BizException(ErrorCode.PARAM_ERROR,
                        "SKU 重复或为空: " + (item == null ? null : item.skuId()));
            }
            if (item.price() == null || item.price().signum() <= 0
                    || item.stock() == null || item.stock() <= 0) {
                throw new BizException(ErrorCode.PARAM_ERROR,
                        "SKU 价格或库存非法: " + item.skuId());
            }
            ordered.add(item);
        }
        ordered.sort(Comparator.comparingLong(SkuItem::skuId));
        return new ValidatedCreate(requestId, List.copyOf(ordered));
    }

    private record ValidatedCreate(String requestId, List<SkuItem> orderedSkus) {
    }
}
