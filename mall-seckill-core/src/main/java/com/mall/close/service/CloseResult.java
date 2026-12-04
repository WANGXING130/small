package com.mall.close.service;

/**
 * 单笔订单关单结果。
 */
public record CloseResult(Status status, long remainingSeconds) {

    public enum Status {
        /** 本次成功关闭 */
        CLOSED,
        /** 已支付/已取消/订单不存在，无需处理 */
        SKIPPED,
        /** 还没到期，按 remainingSeconds 重新投递 */
        NOT_DUE,
        /** 锁忙/临时状态，稍后重试 */
        RETRY
    }

    public static CloseResult closed() {
        return new CloseResult(Status.CLOSED, 0);
    }

    public static CloseResult skipped() {
        return new CloseResult(Status.SKIPPED, 0);
    }

    public static CloseResult notDue(long remainingSeconds) {
        return new CloseResult(Status.NOT_DUE, Math.max(1, remainingSeconds));
    }

    public static CloseResult retry() {
        return new CloseResult(Status.RETRY, 0);
    }
}
