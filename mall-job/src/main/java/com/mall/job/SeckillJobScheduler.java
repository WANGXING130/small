package com.mall.job;

import com.mall.seckill.core.properties.SeckillProperties;
import com.mall.seckill.core.service.SeckillCancelService;
import com.mall.seckill.core.service.SeckillPendingCompensationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 本地调度实现。生产环境应替换为 XXL-Job 分片任务并加分布式锁。
 */
@Component
public class SeckillJobScheduler {

    private static final Logger log = LoggerFactory.getLogger(SeckillJobScheduler.class);

    private final SeckillCancelService cancelService;
    private final SeckillPendingCompensationService compensationService;
    private final SeckillProperties properties;

    public SeckillJobScheduler(SeckillCancelService cancelService,
                               SeckillPendingCompensationService compensationService,
                               SeckillProperties properties) {
        this.cancelService = cancelService;
        this.compensationService = compensationService;
        this.properties = properties;
    }

    @Scheduled(fixedDelayString = "${seckill.job.close-interval-ms:30000}")
    public void closeExpiredOrders() {
        try {
            int count = cancelService.cancelExpired(properties.getJob().getCloseBatch());
            if (count > 0) {
                log.info("close expired orders finished, cancelled={}", count);
            }
        } catch (Exception e) {
            log.error("close expired orders job failed", e);
        }
    }

    @Scheduled(fixedDelayString = "${seckill.job.compensation-interval-ms:60000}")
    public void compensatePending() {
        try {
            int count = compensationService.compensate();
            if (count > 0) {
                log.info("pending compensation finished, processed={}", count);
            }
        } catch (Exception e) {
            log.error("pending compensation job failed", e);
        }
    }
}
