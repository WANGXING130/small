package com.mall.trade.entity;

/**
 * 按 biz_no 查询到的划拨记录摘要，用于释放请求幂等校验。
 */
public record StockAllocationByBizNo(
        long activityId,
        long skuId,
        int quantity,
        int direction,
        int status) {
}
