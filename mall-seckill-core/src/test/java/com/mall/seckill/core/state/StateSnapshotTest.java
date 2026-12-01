package com.mall.seckill.core.state;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StateSnapshotTest {

    @Test
    void shouldParsePending() {
        assertThat(StateSnapshot.parse("PENDING").status()).isEqualTo(SeckillStateStatus.PENDING);
        // 预占 Lua 对新 Pending 会带 attempt 返回，但 state 只存 PENDING
        assertThat(StateSnapshot.parse("PENDING:attempt-1").status()).isEqualTo(SeckillStateStatus.PENDING);
    }

    @Test
    void shouldParseSuccess() {
        StateSnapshot snapshot = StateSnapshot.parse("SUCCESS:order-1");
        assertThat(snapshot.status()).isEqualTo(SeckillStateStatus.SUCCESS);
        assertThat(snapshot.orderNo()).isEqualTo("order-1");
    }

    @Test
    void shouldParseFailedAndCancelled() {
        assertThat(StateSnapshot.parse("FAILED").status()).isEqualTo(SeckillStateStatus.FAILED);
        StateSnapshot cancelled = StateSnapshot.parse("CANCELLED:order-3");
        assertThat(cancelled.status()).isEqualTo(SeckillStateStatus.CANCELLED);
        assertThat(cancelled.orderNo()).isEqualTo("order-3");
    }

    @Test
    void shouldRejectUnknownState() {
        assertThatThrownBy(() -> StateSnapshot.parse("BROKEN"))
                .isInstanceOf(IllegalStateException.class);
    }
}
