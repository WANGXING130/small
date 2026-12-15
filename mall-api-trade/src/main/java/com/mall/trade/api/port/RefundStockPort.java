package com.mall.trade.api.port;

/**
 * 退款库存回补端口，由 trade 域实现；payment 域只依赖本接口。
 */
public interface RefundStockPort {

    void restore(int bizType, String orderNo);

    /**
     * 秒杀订单退款回补：调用方已在事务外解析出秒杀订单行，trade 仅在本地事务内回补普通库存。
     */
    void restoreSeckillLine(String orderNo, long skuId, int quantity);
}
