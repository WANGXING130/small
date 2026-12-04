package com.mall.common.error;

/**
 * 统一错误码。code 与设计文档 10.5 节保持一致。
 */
public enum ErrorCode {

    SUCCESS(0, "OK", 200),

    PARAM_ERROR(1001, "参数错误", 400),
    SIGN_INVALID(1002, "签名/时间戳/nonce 无效", 401),
    ACTIVITY_NOT_OPEN(1003, "活动未开始或已结束", 409),
    TOKEN_INVALID(1004, "令牌无效或已过期", 403),
    RESOURCE_NOT_FOUND(1005, "资源不存在", 404),
    REQUEST_TOO_FREQUENT(1006, "请求过于频繁", 429),
    IDEMPOTENCY_CONFLICT(1007, "重复请求与原请求不一致", 409),
    CONCURRENT_CONFLICT(1008, "并发冲突，请重试", 409),

    SOLD_OUT(2001, "已抢完", 200),
    ALREADY_BOUGHT(2002, "您已购买过该商品", 200),
    ACTIVITY_NOT_FOUND(2003, "活动不存在", 404),
    ACTIVITY_NOT_READY(2004, "活动未就绪", 503),
    SKU_NOT_FOUND(2005, "商品不存在或已下架", 404),
    STOCK_NOT_ENOUGH(2006, "库存不足", 409),

    SYSTEM_BUSY(3002, "系统繁忙，请稍后重试", 503),

    ORDER_NOT_FOUND(4001, "订单不存在", 404),
    ORDER_STATUS_ILLEGAL(4002, "订单状态不允许该操作", 409),
    PAYMENT_NOT_FOUND(4003, "支付单不存在", 404),
    PAYMENT_AMOUNT_MISMATCH(4004, "支付金额与原单不一致", 409),
    PAYMENT_STATUS_ILLEGAL(4005, "支付单状态不允许该操作", 409),

    INTERNAL_ERROR(5001, "内部错误", 500);

    private final int code;
    private final String message;
    private final int httpStatus;

    ErrorCode(int code, String message, int httpStatus) {
        this.code = code;
        this.message = message;
        this.httpStatus = httpStatus;
    }

    public int getCode() {
        return code;
    }

    public String getMessage() {
        return message;
    }

    public int getHttpStatus() {
        return httpStatus;
    }
}
