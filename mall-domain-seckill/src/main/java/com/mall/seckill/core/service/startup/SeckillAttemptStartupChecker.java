package com.mall.seckill.core.service.startup;

import com.mall.seckill.core.properties.SeckillProperties;
import com.mall.seckill.core.repository.SeckillAttemptRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * consumer/job 的 Flyway 关闭，启动时确认 V6 attempt 表及实际列已由 service 应用。
 */
@Component
public class SeckillAttemptStartupChecker implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SeckillAttemptStartupChecker.class);

    private final SeckillAttemptRepository attemptRepository;
    private final SeckillProperties properties;
    private final int maxChecks;

    @Autowired
    public SeckillAttemptStartupChecker(SeckillAttemptRepository attemptRepository,
                                        SeckillProperties properties) {
        this(attemptRepository, properties, 60);
    }

    SeckillAttemptStartupChecker(SeckillAttemptRepository attemptRepository,
                                 SeckillProperties properties, int maxChecks) {
        this.attemptRepository = attemptRepository;
        this.properties = properties;
        this.maxChecks = Math.max(0, maxChecks);
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!properties.getAttempt().isStartupCheck()) {
            return;
        }
        // 允许 service 与本进程同时启动时等待 Flyway 完成
        for (int i = 0; i < maxChecks; i++) {
            if (attemptRepository.schemaReady()) {
                log.info("seckill_attempt schema check passed");
                return;
            }
            try {
                Thread.sleep(1000L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        throw new IllegalStateException(
                "seckill_attempt table is missing or incomplete after 60s. Start mall-seckill-service "
                        + "first to apply V6/V7/V8, or disable seckill.attempt.startup-check for a "
                        + "controlled migration window.");
    }
}
