package com.mall.seckill.api.enums;

/**
 * 秒杀订单状态，与 seckill_order.status 对应。
 */
public enum OrderStatus {

    PENDING_PAYMENT(0),
    PAID(1),
    CANCELLED(2),
    REFUNDED(3);

    private final int code;

    OrderStatus(int code) {
        this.code = code;
    }

    public int getCode() {
        return code;
    }

    public static OrderStatus fromCode(int code) {
        for (OrderStatus status : values()) {
            if (status.code == code) {
                return status;
            }
        }
        throw new IllegalArgumentException("Unknown order status code: " + code);
    }
}
