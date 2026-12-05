package com.mall.seckill.core.state;

/**
 * Redis 状态值（DCL 版）：
 * PENDING:<attempt>
 * SUCCESS:orderNo
 * FAILED
 * CANCELLED:orderNo
 * REFUNDED:orderNo
 *
 * PENDING 记录发起预占的 attempt，便于回查/补偿判断归属；
 * 终态仍然只依赖 orderNo。
 */
public record StateSnapshot(SeckillStateStatus status, String orderNo, String attempt) {

    public StateSnapshot(SeckillStateStatus status, String orderNo) {
        this(status, orderNo, null);
    }

    public static StateSnapshot parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        int idx = raw.indexOf(':');
        String head = idx < 0 ? raw : raw.substring(0, idx);
        String tail = idx < 0 ? null : raw.substring(idx + 1);
        return switch (head) {
            case "PENDING" -> new StateSnapshot(SeckillStateStatus.PENDING, null, tail);
            case "SUCCESS" -> new StateSnapshot(SeckillStateStatus.SUCCESS, tail, null);
            case "FAILED" -> new StateSnapshot(SeckillStateStatus.FAILED, null, null);
            case "CANCELLED" -> new StateSnapshot(SeckillStateStatus.CANCELLED, tail, null);
            case "REFUNDED" -> new StateSnapshot(SeckillStateStatus.REFUNDED, tail, null);
            default -> throw new IllegalStateException("unknown seckill state: " + raw);
        };
    }

    public boolean isTerminal() {
        return status == SeckillStateStatus.SUCCESS
                || status == SeckillStateStatus.FAILED
                || status == SeckillStateStatus.CANCELLED
                || status == SeckillStateStatus.REFUNDED;
    }
}
