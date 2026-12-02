package com.mall.payment.channel;

/**
 * 渠道下单结果：收银台地址 + 渠道侧交易号（mock 渠道先给一个占位）。
 */
public record PaymentIntent(String payUrl, String channelTxnNo) {
}
