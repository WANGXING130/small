package com.mall.trade.exception;

/**
 * 并发下同一 (userId, clientRequestId) 撞唯一键。
 * 事务必须回滚，由上层在新事务/新连接中重新查询已有订单后返回。
 */
public class DuplicateClientRequestException extends RuntimeException {

    private final long userId;
    private final String clientRequestId;

    public DuplicateClientRequestException(long userId, String clientRequestId) {
        super("duplicate clientRequestId: userId=" + userId + ", clientRequestId=" + clientRequestId);
        this.userId = userId;
        this.clientRequestId = clientRequestId;
    }

    public long getUserId() {
        return userId;
    }

    public String getClientRequestId() {
        return clientRequestId;
    }
}
