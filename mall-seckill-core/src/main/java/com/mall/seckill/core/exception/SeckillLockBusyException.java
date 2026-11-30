package com.mall.seckill.core.exception;

/**
 * 消费者未在等待窗口内拿到用户+SKU 锁，交由 MQ 重试。
 */
public class SeckillLockBusyException extends RuntimeException {

    public SeckillLockBusyException(String message) {
        super(message);
    }
}
