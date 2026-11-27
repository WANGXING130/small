package com.mall.seckill.core.state;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StateSnapshotTest {

    @Test
    void shouldParsePending() {
        StateSnapshot snapshot = StateSnapshot.parse("PENDING:attempt-1");
        assertThat(snapshot.status()).isEqualTo(SeckillStateStatus.PENDING);
        assertThat(snapshot.attempt()).isEqualTo("attempt-1");
        assertThat(snapshot.orderNo()).isNull();
    }

    @Test
    void shouldParseSuccess() {
        StateSnapshot snapshot = StateSnapshot.parse("SUCCESS:attempt-1:order-1");
        assertThat(snapshot.status()).isEqualTo(SeckillStateStatus.SUCCESS);
        assertThat(snapshot.attempt()).isEqualTo("attempt-1");
        assertThat(snapshot.orderNo()).isEqualTo("order-1");
    }

    @Test
    void shouldParseFailedAndCancelled() {
        assertThat(StateSnapshot.parse("FAILED:attempt-2").status()).isEqualTo(SeckillStateStatus.FAILED);
        StateSnapshot cancelled = StateSnapshot.parse("CANCELLED:attempt-3:order-3");
        assertThat(cancelled.status()).isEqualTo(SeckillStateStatus.CANCELLED);
        assertThat(cancelled.orderNo()).isEqualTo("order-3");
    }

    @Test
    void shouldRejectInvalidState() {
        assertThatThrownBy(() -> StateSnapshot.parse("BROKEN"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> StateSnapshot.parse("UNKNOWN:abc"))
                .isInstanceOf(IllegalStateException.class);
    }
}
