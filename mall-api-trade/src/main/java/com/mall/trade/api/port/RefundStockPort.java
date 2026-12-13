package com.mall.trade.api.port;

/**
 * 退款库存回补端口，由 trade 域实现；payment 域只依赖本接口。
 */
public interface RefundStockPort {

    void restore(int bizType, String orderNo);
}
