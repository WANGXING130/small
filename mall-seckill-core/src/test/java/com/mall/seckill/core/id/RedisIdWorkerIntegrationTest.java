package com.mall.seckill.core.id;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 真实 Redis 验证 RedisIdWorker 的位布局、日序列、TTL 与并发唯一性。
 * 没有可用 Docker 时自动跳过；CI 的跳过检查会兜底。
 */
@Testcontainers(disabledWithoutDocker = true)
class RedisIdWorkerIntegrationTest {

    private static final Instant NOW = Instant.parse("2026-12-10T12:34:56Z");
    private static final long BEGIN_TIMESTAMP = 1640995200L;
    private static final int COUNT_BITS = 32;

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7")
            .withExposedPorts(6379);

    private static LettuceConnectionFactory factory;
    private static StringRedisTemplate redis;

    private RedisIdWorker worker;

    @BeforeAll
    static void setUpClass() {
        RedisStandaloneConfiguration standalone = new RedisStandaloneConfiguration(
                REDIS.getHost(), REDIS.getMappedPort(6379));
        factory = new LettuceConnectionFactory(standalone);
        factory.afterPropertiesSet();
        redis = new StringRedisTemplate(factory);
        redis.afterPropertiesSet();
    }

    @AfterAll
    static void tearDownClass() {
        if (factory != null) {
            factory.destroy();
        }
    }

    @BeforeEach
    void setUp() {
        redis.execute((RedisCallback<Void>) connection -> {
            connection.serverCommands().flushDb();
            return null;
        });
        worker = new RedisIdWorker(redis, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void shouldPackTimestampAndDailySequence() {
        long timeStamp = NOW.getEpochSecond() - BEGIN_TIMESTAMP;

        assertThat(worker.nextId("order")).isEqualTo((timeStamp << COUNT_BITS) | 1L);
        assertThat(worker.nextId("order")).isEqualTo((timeStamp << COUNT_BITS) | 2L);
    }

    @Test
    void shouldSetCounterTtl() {
        worker.nextId("order");

        Long ttl = redis.getExpire(counterKey("order", NOW), TimeUnit.SECONDS);
        assertThat(ttl).isNotNull().isBetween(1L, 2L * 24 * 3600);
    }

    @Test
    void shouldGenerateUniqueIdsUnderConcurrency() throws Exception {
        int threads = 8;
        int perThread = 500;
        Set<Long> ids = ConcurrentHashMap.newKeySet();
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        try {
            for (int t = 0; t < threads; t++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    for (int i = 0; i < perThread; i++) {
                        ids.add(worker.nextId("concurrent"));
                    }
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> future : futures) {
                future.get(10, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(ids).hasSize(threads * perThread);
    }

    @Test
    void shouldDistinguishSameSequenceOnDifferentDays() {
        RedisIdWorker day1 = new RedisIdWorker(redis, Clock.fixed(NOW, ZoneOffset.UTC));
        RedisIdWorker day2 = new RedisIdWorker(redis,
                Clock.fixed(NOW.plus(1, ChronoUnit.DAYS), ZoneOffset.UTC));

        assertThat(day1.nextId("order")).isNotEqualTo(day2.nextId("order"));
    }

    @Test
    void shouldRejectDailySequenceOverflow() {
        redis.opsForValue().set(counterKey("order", NOW),
                String.valueOf((1L << COUNT_BITS) - 1));

        assertThatThrownBy(() -> worker.nextId("order"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("invalid redis id sequence");
    }

    private static String counterKey(String prefix, Instant at) {
        return "icr:" + prefix + ":" + at.atZone(ZoneOffset.UTC).toLocalDate()
                .format(DateTimeFormatter.BASIC_ISO_DATE);
    }
}
