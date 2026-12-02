package com.mall.payment.channel;

import java.math.BigDecimal;

/**
 * 支付渠道抽象。接入真实渠道时实现该接口，并替换配置中的 channel 名称。
 */
public interface PaymentChannel {

    String name();

    PaymentIntent create(String payNo, String orderNo, BigDecimal amount);

    /**
     * 校验回调签名，失败抛 SIGN_INVALID。
     */
    void verifyCallback(String rawBody, String signature);
}
