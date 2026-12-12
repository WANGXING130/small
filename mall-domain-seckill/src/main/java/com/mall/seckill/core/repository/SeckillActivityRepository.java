package com.mall.seckill.core.repository;

import com.mall.seckill.core.entity.SeckillActivity;
import com.mall.seckill.core.repository.mapper.ActivityInsertParam;
import com.mall.seckill.core.repository.mapper.SeckillActivityMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 秒杀活动仓储：对外保留原 JdbcTemplate 仓储的 API，内部委托 MyBatis mapper。
 */
@Repository
@RequiredArgsConstructor
public class SeckillActivityRepository {

    private final SeckillActivityMapper mapper;

    public long insert(String name, String requestId, LocalDateTime startTime, LocalDateTime endTime,
                       int payTimeoutSeconds, boolean releaseQuotaOnCancel) {
        ActivityInsertParam param = new ActivityInsertParam(null, name, requestId, startTime,
                endTime, payTimeoutSeconds, releaseQuotaOnCancel);
        mapper.insert(param);
        if (param.getId() == null) {
            throw new IllegalStateException("failed to generate activity id");
        }
        return param.getId();
    }

    public Optional<Long> findIdByRequestId(String requestId) {
        return Optional.ofNullable(mapper.findIdByRequestId(requestId));
    }

    public Optional<SeckillActivity> findById(long id) {
        return Optional.ofNullable(mapper.findById(id));
    }

    public int updatePreheatStatus(long id, int preheatStatus) {
        return mapper.updatePreheatStatus(id, preheatStatus);
    }

    /**
     * 游标分页：只取 id > afterId 的活动，避免固定扫描前 N 条导致饥饿。
     * 活动结束后仍保留一天，用于清理可能残留的 pending 请求。
     */
    public List<SeckillActivity> findCompensatableAfter(LocalDateTime now, long afterId, int limit) {
        return mapper.findCompensatableAfter(now.minusDays(1), afterId, limit);
    }

    /**
     * 已结束且存在普通库存划拨记录、尚未回收的活动。
     */
    public List<Long> findRecyclable(LocalDateTime cutoff, int limit) {
        return mapper.findRecyclable(cutoff, limit);
    }

    public int markRecycled(long activityId) {
        return mapper.markRecycled(activityId);
    }

    /**
     * 主动取消活动并标记库存已释放。
     * 已结束（status=3）但尚未回收的活动也允许手动取消，用于回收 Job 异常时兜底。
     */
    public int markCancelled(long activityId) {
        return mapper.markCancelled(activityId);
    }
}
