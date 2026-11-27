package com.mall.seckill.core.state;

/**
 * Redis 状态值：
 * PENDING:attempt
 * SUCCESS:attempt:orderNo
 * FAILED:attempt
 * CANCELLED:attempt:orderNo
 */
public record StateSnapshot(SeckillStateStatus status, String attempt, String orderNo) {

    public static StateSnapshot parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String[] parts = raw.split(":", 3);
        if (parts.length < 2) {
            throw new IllegalStateException("invalid seckill state: " + raw);
        }
        return switch (parts[0]) {
            case "PENDING" -> new StateSnapshot(SeckillStateStatus.PENDING, parts[1], null);
            case "FAILED" -> new StateSnapshot(SeckillStateStatus.FAILED, parts[1], null);
            case "SUCCESS" -> new StateSnapshot(SeckillStateStatus.SUCCESS, parts[1],
                    parts.length > 2 ? parts[2] : null);
            case "CANCELLED" -> new StateSnapshot(SeckillStateStatus.CANCELLED, parts[1],
                    parts.length > 2 ? parts[2] : null);
            default -> throw new IllegalStateException("unknown seckill state: " + raw);
        };
    }

    public boolean isTerminal() {
        return status == SeckillStateStatus.SUCCESS
                || status == SeckillStateStatus.FAILED
                || status == SeckillStateStatus.CANCELLED;
    }
}
