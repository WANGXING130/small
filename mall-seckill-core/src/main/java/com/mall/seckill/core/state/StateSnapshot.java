package com.mall.seckill.core.state;

/**
 * Redis 状态值（DCL 版）：
 * PENDING
 * SUCCESS:orderNo
 * FAILED
 * CANCELLED:orderNo
 *
 * attempt 不写入 state，由 processed Set 承担去重。
 */
public record StateSnapshot(SeckillStateStatus status, String orderNo) {

    public static StateSnapshot parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        int idx = raw.indexOf(':');
        String head = idx < 0 ? raw : raw.substring(0, idx);
        String tail = idx < 0 ? null : raw.substring(idx + 1);
        return switch (head) {
            // 预占 Lua 对新 Pending 会返回 PENDING:attempt，state 本身只存 PENDING
            case "PENDING" -> new StateSnapshot(SeckillStateStatus.PENDING, null);
            case "SUCCESS" -> new StateSnapshot(SeckillStateStatus.SUCCESS, tail);
            case "FAILED" -> new StateSnapshot(SeckillStateStatus.FAILED, null);
            case "CANCELLED" -> new StateSnapshot(SeckillStateStatus.CANCELLED, tail);
            default -> throw new IllegalStateException("unknown seckill state: " + raw);
        };
    }

    public boolean isTerminal() {
        return status == SeckillStateStatus.SUCCESS
                || status == SeckillStateStatus.FAILED
                || status == SeckillStateStatus.CANCELLED;
    }
}
