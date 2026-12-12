package com.mall.seckill.core.service.api;

import com.mall.common.error.BizException;
import com.mall.common.error.ErrorCode;
import com.mall.seckill.api.dto.TokenResponse;
import com.mall.seckill.core.properties.SeckillProperties;
import com.mall.seckill.core.redis.SeckillKeyBuilder;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.util.HexFormat;

/**
 * 动态令牌：活动开始前短时下发，绑定用户 + SKU，防脚本提前刷单。
 */
@Service
public class SeckillTokenService {

    private static final String HMAC_ALGORITHM = "HmacSHA256";

    private final StringRedisTemplate redis;
    private final SeckillKeyBuilder keys;
    private final SeckillProperties properties;
    private final Clock clock;

    public SeckillTokenService(StringRedisTemplate redis,
                               SeckillKeyBuilder keys,
                               SeckillProperties properties,
                               Clock clock) {
        this.redis = redis;
        this.keys = keys;
        this.properties = properties;
        this.clock = clock;
    }

    public TokenResponse issue(long userId, long activityId, long skuId) {
        long ttlSeconds = properties.getToken().getTtlSeconds();
        long expireAt = clock.millis() + ttlSeconds * 1000L;
        String token = expireAt + "." + sign(activityId, skuId, userId, expireAt);
        redis.opsForValue().set(keys.tokenKey(activityId, skuId, userId), token, Duration.ofSeconds(ttlSeconds));
        return new TokenResponse(token, expireAt);
    }

    public void validate(long userId, long activityId, long skuId, String token) {
        if (token == null || token.isBlank()) {
            throw new BizException(ErrorCode.TOKEN_INVALID);
        }
        int dot = token.indexOf('.');
        if (dot <= 0 || dot == token.length() - 1) {
            throw new BizException(ErrorCode.TOKEN_INVALID);
        }
        long expireAt;
        try {
            expireAt = Long.parseLong(token.substring(0, dot));
        } catch (NumberFormatException e) {
            throw new BizException(ErrorCode.TOKEN_INVALID);
        }
        if (clock.millis() > expireAt) {
            throw new BizException(ErrorCode.TOKEN_INVALID);
        }
        String expected = expireAt + "." + sign(activityId, skuId, userId, expireAt);
        if (!constantTimeEquals(expected, token)) {
            throw new BizException(ErrorCode.TOKEN_INVALID);
        }
        String stored = redis.opsForValue().get(keys.tokenKey(activityId, skuId, userId));
        if (!constantTimeEquals(stored, token)) {
            throw new BizException(ErrorCode.TOKEN_INVALID);
        }
    }

    private String sign(long activityId, long skuId, long userId, long expireAt) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(properties.getToken().getSecret().getBytes(StandardCharsets.UTF_8),
                    HMAC_ALGORITHM));
            String data = activityId + ":" + skuId + ":" + userId + ":" + expireAt;
            return HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("failed to sign seckill token", e);
        }
    }

    private static boolean constantTimeEquals(String left, String right) {
        if (left == null || right == null) {
            return false;
        }
        return MessageDigest.isEqual(left.getBytes(StandardCharsets.UTF_8),
                right.getBytes(StandardCharsets.UTF_8));
    }
}
