package com.mall.seckill.core.exception;

/**
 * 无法通过重试修复的消息异常（如 SKU 配置丢失），需回滚并置为失败。
 */
public class PermanentMessageException extends RuntimeException {

    public PermanentMessageException(String message) {
        super(message);
    }
}
