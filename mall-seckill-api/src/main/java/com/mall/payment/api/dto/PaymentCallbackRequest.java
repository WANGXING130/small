package com.mall.payment.api.dto;

import java.math.BigDecimal;

/**
 * 渠道回调请求体（mock 渠道协议）。
 */
public record PaymentCallbackRequest(
        String payNo,
        String channelTxnNo,
        BigDecimal amount,
        String status,
        Long timestamp,
        String failReason) {
}
