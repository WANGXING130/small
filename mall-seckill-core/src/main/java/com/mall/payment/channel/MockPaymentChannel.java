package com.mall.payment.channel;

import com.mall.common.error.BizException;
import com.mall.common.error.ErrorCode;
import com.mall.seckill.core.properties.SeckillProperties;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

/**
 * mock 支付渠道：HMAC-SHA256 签名，用于本地/联调验证回调链路。
 * 真实渠道接入时实现 PaymentChannel 并替换 seckill.payment.channel。
 */
@Component
public class MockPaymentChannel implements PaymentChannel {

    private static final String HMAC_SHA256 = "HmacSHA256";

    private final SeckillProperties properties;

    public MockPaymentChannel(SeckillProperties properties) {
        this.properties = properties;
    }

    @Override
    public String name() {
        return "mock";
    }

    @Override
    public PaymentIntent create(String payNo, String orderNo, BigDecimal amount) {
        return new PaymentIntent("mock://pay/" + payNo, "MOCK-" + payNo);
    }

    @Override
    public void verifyCallback(String rawBody, String signature) {
        if (signature == null || signature.isBlank()) {
            throw new BizException(ErrorCode.SIGN_INVALID);
        }
        String expected = sign(properties.getPayment().getMockSecret(), rawBody);
        if (!MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                signature.trim().toLowerCase().getBytes(StandardCharsets.UTF_8))) {
            throw new BizException(ErrorCode.SIGN_INVALID);
        }
    }

    public static String sign(String secret, String rawBody) {
        try {
            Mac mac = Mac.getInstance(HMAC_SHA256);
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), HMAC_SHA256));
            return HexFormat.of().formatHex(mac.doFinal(rawBody.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("failed to sign payment callback", e);
        }
    }
}
