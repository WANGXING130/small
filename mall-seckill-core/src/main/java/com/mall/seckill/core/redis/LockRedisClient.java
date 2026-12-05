package com.mall.seckill.core.redis;

import com.mall.seckill.core.properties.SeckillProperties;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.data.redis.connection.RedisPassword;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.util.List;

/**
 * 专用锁 Redis 客户端。
 *
 * <p>锁 key 不参与库存 Lua，使用独立 RedisConnectionFactory/模板，
 * 不影响主 Redis 中 stock/state/pending/token 的连接配置。</p>
 */
@Component
public class LockRedisClient implements InitializingBean, DisposableBean {

    private static final DefaultRedisScript<Long> UNLOCK_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('GET', KEYS[1]) == ARGV[1] then "
                    + "return redis.call('DEL', KEYS[1]) else return 0 end",
            Long.class);

    private final LettuceConnectionFactory factory;
    private final StringRedisTemplate template;

    public LockRedisClient(SeckillProperties properties) {
        SeckillProperties.Lock.LockRedis config = properties.getLock().getRedis();
        RedisStandaloneConfiguration standalone = new RedisStandaloneConfiguration(
                config.getHost(), config.getPort());
        standalone.setDatabase(Math.max(0, config.getDatabase()));
        if (StringUtils.hasText(config.getPassword())) {
            standalone.setPassword(RedisPassword.of(config.getPassword()));
        }
        LettuceClientConfiguration clientConfig = LettuceClientConfiguration.builder()
                .commandTimeout(Duration.ofMillis(Math.max(100, config.getTimeoutMillis())))
                .build();
        this.factory = new LettuceConnectionFactory(standalone, clientConfig);
        this.template = new StringRedisTemplate(factory);
    }

    @Override
    public void afterPropertiesSet() throws Exception {
        factory.afterPropertiesSet();
        template.afterPropertiesSet();
    }

    public boolean tryLock(String key, String token, Duration lease) {
        Boolean acquired = template.opsForValue().setIfAbsent(key, token, lease);
        return Boolean.TRUE.equals(acquired);
    }

    public void unlock(String key, String token) {
        template.execute(UNLOCK_SCRIPT, List.of(key), token);
    }

    @Override
    public void destroy() {
        factory.destroy();
    }
}
