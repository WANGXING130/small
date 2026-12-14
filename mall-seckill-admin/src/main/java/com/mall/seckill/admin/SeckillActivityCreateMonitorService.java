package com.mall.seckill.admin;

import com.mall.seckill.api.enums.ActivityCreateStatus;
import com.mall.seckill.core.entity.SeckillActivityCreation;
import com.mall.seckill.core.repository.SeckillActivityRepository;
import com.mall.trade.api.port.InventoryAllocationPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import lombok.RequiredArgsConstructor;

/**
 * 活动创建失败扫描与只读对账。
 *
 * <p>只发现、不自动修复：超时创建中标记为需人工处理；对账只输出报告和指标。</p>
 */
@Service
@RequiredArgsConstructor
public class SeckillActivityCreateMonitorService {

    private static final Logger log = LoggerFactory.getLogger(SeckillActivityCreateMonitorService.class);

    private final SeckillActivityRepository activityRepository;
    private final InventoryAllocationPort inventoryAllocationPort;

    public int markStuckCreations(long stuckSeconds, int limit) {
        LocalDateTime cutoff = LocalDateTime.now().minusSeconds(Math.max(1, stuckSeconds));
        int marked = activityRepository.markStuckCreations(cutoff, Math.max(1, limit));
        if (marked > 0) {
            log.warn("stuck activity creations marked MANUAL_REVIEW, count={}, cutoff={}",
                    marked, cutoff);
        }
        return marked;
    }

    /**
     * 只读对账：
     * <ul>
     *   <li>ACTIVE 活动没有有效划拨；</li>
     *   <li>ABORTED 活动仍有未回收划拨（孤儿划拨）；</li>
     *   <li>ABORTING 活动仍有未回收划拨（中止释放未完成，需要人工继续 abort）。</li>
     * </ul>
     * MANUAL_REVIEW 阶段存在划拨是正常中间态，不计入异常。
     */
    public ActivityCreateReconcileResult reconcile(int limit) {
        int safeLimit = Math.min(Math.max(1, limit), 200);
        int checked = 0;
        List<String> details = new ArrayList<>();
        checked += checkRows(activityRepository.findActiveCreations(safeLimit),
                false, details);
        checked += checkStatus(ActivityCreateStatus.ABORTED, safeLimit, true, details);
        checked += checkStatus(ActivityCreateStatus.ABORTING, safeLimit, true, details);
        if (!details.isEmpty()) {
            log.warn("activity create reconcile anomalies. checked={}, details={}",
                    checked, details);
        }
        return new ActivityCreateReconcileResult(checked, details.size(), List.copyOf(details));
    }

    private int checkStatus(ActivityCreateStatus status, int limit,
                            boolean allocationIsAnomaly, List<String> details) {
        return checkRows(activityRepository.findCreationsByCreateStatus(status.code(), limit),
                allocationIsAnomaly, details);
    }

    private int checkRows(List<SeckillActivityCreation> rows,
                          boolean allocationIsAnomaly, List<String> details) {
        int checked = 0;
        for (SeckillActivityCreation row : rows) {
            checked++;
            boolean hasAllocation = inventoryAllocationPort
                    .findSeckillReservation(row.id()).isPresent();
            String statusName = ActivityCreateStatus.fromCode(row.createStatus()).name();
            if (allocationIsAnomaly && hasAllocation) {
                details.add(statusName + "_WITH_ALLOCATION:" + row.id());
            } else if (!allocationIsAnomaly && !hasAllocation) {
                details.add(statusName + "_WITHOUT_ALLOCATION:" + row.id());
            }
        }
        return checked;
    }

    public record ActivityCreateReconcileResult(int checked, int anomalies, List<String> details) {
    }
}
