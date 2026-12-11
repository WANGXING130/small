package com.mall.seckill.core.service.job;

import com.mall.seckill.core.entity.SeckillAttempt;
import com.mall.seckill.core.properties.SeckillProperties;
import com.mall.seckill.core.redis.SeckillStateStore;
import com.mall.seckill.core.repository.SeckillAttemptRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

/**
 * seckill_attempt 清理：
 *
 * <p>主路径按活动结束时间清理：state TTL 最晚是
 * {@code activity.end_time + state.retentionHours}，所以只删除
 * {@code end_time < now - state.retentionHours} 的活动对应 attempt。</p>
 *
 * <p>state 是 per (activity, sku) 的 Hash，EXPIRE 是 key 级别的；退款/修复可能把
 * 整个 Hash 的 TTL 往后延，因此删除前还要确认该用户的 state 字段和 pending
 * 成员都不存在。否则会删掉仍被 PENDING 引用的 attempt，导致 API 无法收敛。</p>
 *
 * <p>孤儿 attempt（活动行已不存在）用 retentionDays 兜底，正常不会出现。</p>
 */
@Service
public class SeckillAttemptCleanupService {

    private static final Logger log = LoggerFactory.getLogger(SeckillAttemptCleanupService.class);
    /**
     * 单轮最多删除的批次数，避免清理任务长时间占用连接。
     */
    private static final int MAX_BATCHES_PER_RUN = 10;

    private final SeckillAttemptRepository attemptRepository;
    private final SeckillStateStore stateStore;
    private final SeckillProperties properties;

    public SeckillAttemptCleanupService(SeckillAttemptRepository attemptRepository,
                                        SeckillStateStore stateStore,
                                        SeckillProperties properties) {
        this.attemptRepository = attemptRepository;
        this.stateStore = stateStore;
        this.properties = properties;
    }

    public int cleanup() {
        int batch = Math.max(1, properties.getAttempt().getCleanBatch());
        int total = 0;
        int rounds = 0;

        LocalDateTime now = LocalDateTime.now();
        long stateRetentionHours = Math.max(0, properties.getState().getRetentionHours());
        LocalDateTime activityCutoff = now.minusHours(stateRetentionHours);

        // 1. 活动已结束且 state 保留期已过：主清理路径；删除前确认 state/pending 不再引用。
        while (rounds < MAX_BATCHES_PER_RUN) {
            List<SeckillAttempt> attempts =
                    attemptRepository.findAttemptsByActivityEndBefore(activityCutoff, batch);
            if (attempts.isEmpty()) {
                break;
            }
            List<String> deletable = attempts.stream()
                    .filter(attempt -> !stillReferenced(attempt))
                    .map(SeckillAttempt::attemptId)
                    .toList();
            if (deletable.isEmpty()) {
                // 本批都还被 state/pending 引用，等下一轮；避免原地空转。
                break;
            }
            total += attemptRepository.deleteByAttemptIds(deletable);
            rounds++;
            if (attempts.size() < batch) {
                break;
            }
        }

        // 2. 孤儿 attempt 兜底：正常不会出现，活动行被手工删除时才可能。
        int configuredDays = Math.max(1, properties.getAttempt().getRetentionDays());
        int stateDays = (properties.getState().getRetentionHours() + 23) / 24;
        int orphanRetentionDays = Math.max(configuredDays, stateDays + 1);
        if (orphanRetentionDays != configuredDays) {
            log.warn("seckill attempt orphan retention ({}d) is shorter than state retention ({}h); "
                            + "using {}d instead",
                    configuredDays, properties.getState().getRetentionHours(), orphanRetentionDays);
        }
        LocalDateTime orphanCutoff = now.minusDays(orphanRetentionDays);

        while (rounds < MAX_BATCHES_PER_RUN) {
            List<SeckillAttempt> attempts =
                    attemptRepository.findOrphanAttemptsBefore(orphanCutoff, batch);
            if (attempts.isEmpty()) {
                break;
            }
            List<String> deletable = attempts.stream()
                    .filter(attempt -> !stillReferenced(attempt))
                    .map(SeckillAttempt::attemptId)
                    .toList();
            if (deletable.isEmpty()) {
                break;
            }
            total += attemptRepository.deleteByAttemptIds(deletable);
            rounds++;
            if (attempts.size() < batch) {
                break;
            }
        }

        if (total > 0) {
            log.info("cleaned {} seckill attempt rows; activityCutoff={}, orphanCutoff={}",
                    total, activityCutoff, orphanCutoff);
        }
        return total;
    }

    /**
     * state Hash 的 TTL 是 key 级别，可能被退款/修复延长；不能只看 activity.end_time。
     * 只要该用户仍有 state 字段或 pending 成员，就保留 attempt 行。
     */
    private boolean stillReferenced(SeckillAttempt attempt) {
        try {
            if (stateStore.get(attempt.activityId(), attempt.skuId(), attempt.userId()).isPresent()) {
                return true;
            }
            return stateStore.pendingScore(attempt.activityId(), attempt.skuId(), attempt.userId(),
                    attempt.attemptId()).isPresent();
        } catch (RuntimeException e) {
            log.warn("check state/pending failed, keep attempt this round. attempt={}",
                    attempt.attemptId(), e);
            return true;
        }
    }
}
