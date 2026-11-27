package com.mall.seckill.core.exception;

/**
 * Redis 显示有库存，但 DB 条件扣减失败，说明两侧库存已漂移。
 */
public class StockInconsistentException extends RuntimeException {

    public StockInconsistentException(String message) {
        super(message);
    }
}
