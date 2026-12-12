package com.mall.seckill.core.entity;

/**
 * 交易/库存对账结果：扫描活动数、异常数。
 */
public record TradeReconcileResult(int activities, int anomalies) {
}
