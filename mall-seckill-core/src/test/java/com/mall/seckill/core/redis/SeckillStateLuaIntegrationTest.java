package com.mall.seckill.core.redis;

import com.mall.seckill.core.properties.SeckillProperties;
import com.mall.seckill.core.service.SeckillActivityGuard;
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

import java.time.Duration;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 真实 Redis 验证 DCL 脚本的 TTL 与 attempt 归属语义。
 * 没有可用 Docker 时自动跳过；CI 的跳过检查会兜底。
 */
@Testcontainers(disabledWithoutDocker = true)
class SeckillStateLuaIntegrationTest {

    private static final long ACTIVITY_ID = 1001L;
    private static final long SKU_ID = 2001L;
    private static final long USER_ID = 9L;
    private static final String USER = String.valueOf(USER_ID);

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7")
            .withExposedPorts(6379);

    private static LettuceConnectionFactory factory;
    private static StringRedisTemplate redis;
    private static SeckillLuaExecutor executor;
    private static SeckillKeyBuilder keys;

    private String stockKey;
    private String stateKey;
    private String processedKey;
    private String pendingKey;

    @BeforeAll
    static void setUpClass() {
        RedisStandaloneConfiguration standalone = new RedisStandaloneConfiguration(
                REDIS.getHost(), REDIS.getMappedPort(6379));
        factory = new LettuceConnectionFactory(standalone);
        factory.afterPropertiesSet();
        redis = new StringRedisTemplate(factory);
        redis.afterPropertiesSet();
        keys = new SeckillKeyBuilder();
        SeckillActivityGuard guard = new SeckillActivityGuard(redis, keys);
        executor = new SeckillLuaExecutor(redis, keys, new SeckillProperties(), guard);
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
        stockKey = keys.stockKey(ACTIVITY_ID, SKU_ID);
        stateKey = keys.stateKey(ACTIVITY_ID, SKU_ID);
        processedKey = keys.processedKey(ACTIVITY_ID, SKU_ID);
        pendingKey = keys.pendingKey(ACTIVITY_ID, SKU_ID);
    }

    @Test
    void shouldNotShortenStateTtlWhenMarkingRefunded() {
        redis.opsForHash().put(stateKey, USER, "SUCCESS:S-1");
        redis.expire(stateKey, Duration.ofDays(30));

        assertThat(executor.markRefunded(ACTIVITY_ID, SKU_ID, USER_ID, "att-1", "S-1")).isTrue();

        assertThat(redis.opsForHash().get(stateKey, USER)).isEqualTo("REFUNDED:S-1");
        Long ttl = redis.getExpire(stateKey, TimeUnit.SECONDS);
        assertThat(ttl).isNotNull().isGreaterThan(Duration.ofDays(29).getSeconds());
    }

    @Test
    void shouldRestoreSupersededReservationWithoutOverwritingNewPendingState() {
        redis.opsForValue().set(stockKey, "5");
        redis.opsForHash().put(stateKey, USER, "PENDING:att-2");
        redis.opsForZSet().add(pendingKey, USER + ":att-1", 1);

        int result = executor.repairMissingReservation(ACTIVITY_ID, SKU_ID, USER_ID,
                "att-1", "", true);

        assertThat(result).isEqualTo(1);
        assertThat(redis.opsForValue().get(stockKey)).isEqualTo("6");
        assertThat(redis.opsForHash().get(stateKey, USER)).isEqualTo("PENDING:att-2");
        assertThat(redis.opsForZSet().score(pendingKey, USER + ":att-1")).isNull();
    }

    @Test
    void shouldKeepActivePendingReservationUntouched() {
        redis.opsForValue().set(stockKey, "5");
        redis.opsForHash().put(stateKey, USER, "PENDING:att-1");
        redis.opsForZSet().add(pendingKey, USER + ":att-1", 1);

        int result = executor.repairMissingReservation(ACTIVITY_ID, SKU_ID, USER_ID,
                "att-1", "", true);

        assertThat(result).isZero();
        assertThat(redis.opsForValue().get(stockKey)).isEqualTo("5");
        assertThat(redis.opsForZSet().score(pendingKey, USER + ":att-1")).isNotNull();
    }

    @Test
    void shouldSkipRestoreWhenAttemptAlreadyProcessed() {
        redis.opsForValue().set(stockKey, "5");
        redis.opsForHash().put(stateKey, USER, "PENDING:att-2");
        redis.opsForSet().add(processedKey, "att-1");
        redis.opsForZSet().add(pendingKey, USER + ":att-1", 1);

        int result = executor.repairMissingReservation(ACTIVITY_ID, SKU_ID, USER_ID,
                "att-1", "", true);

        assertThat(result).isZero();
        assertThat(redis.opsForValue().get(stockKey)).isEqualTo("5");
        assertThat(redis.opsForZSet().score(pendingKey, USER + ":att-1")).isNull();
        assertThat(redis.opsForHash().get(stateKey, USER)).isEqualTo("PENDING:att-2");
    }

    @Test
    void shouldReleaseSupersededAttemptAndWriteOrderState() {
        redis.opsForValue().set(stockKey, "5");
        redis.opsForHash().put(stateKey, USER, "PENDING:att-1");
        redis.opsForZSet().add(pendingKey, USER + ":att-1", 1);

        assertThat(executor.supersede(ACTIVITY_ID, SKU_ID, USER_ID, "att-1", "SUCCESS:S-1"))
                .isTrue();

        assertThat(redis.opsForValue().get(stockKey)).isEqualTo("6");
        assertThat(redis.opsForHash().get(stateKey, USER)).isEqualTo("SUCCESS:S-1");
        assertThat(redis.opsForZSet().score(pendingKey, USER + ":att-1")).isNull();
        assertThat(redis.opsForSet().isMember(processedKey, "att-1")).isTrue();
    }
}
