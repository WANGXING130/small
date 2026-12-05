package com.mall.seckill.core.state;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StateSnapshotTest {

    @Test
    void shouldParsePending() {
        assertThat(StateSnapshot.parse("PENDING").status()).isEqualTo(SeckillStateStatus.PENDING);
        StateSnapshot pending = StateSnapshot.parse("PENDING:attempt-1");
        assertThat(pending.status()).isEqualTo(SeckillStateStatus.PENDING);
        assertThat(pending.attempt()).isEqualTo("attempt-1");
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
    void shouldParseRefundedAsTerminal() {
        StateSnapshot snapshot = StateSnapshot.parse("REFUNDED:order-4");
        assertThat(snapshot.status()).isEqualTo(SeckillStateStatus.REFUNDED);
        assertThat(snapshot.orderNo()).isEqualTo("order-4");
        assertThat(snapshot.isTerminal()).isTrue();
    }

    @Test
    void shouldRejectUnknownState() {
        assertThatThrownBy(() -> StateSnapshot.parse("BROKEN"))
                .isInstanceOf(IllegalStateException.class);
    }
}
