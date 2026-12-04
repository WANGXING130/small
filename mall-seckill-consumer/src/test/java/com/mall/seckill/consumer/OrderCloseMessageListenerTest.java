package com.mall.seckill.consumer;

import com.mall.close.mq.OrderCloseMessagePublisher;
import com.mall.close.service.CloseResult;
import com.mall.close.service.OrderCloseService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OrderCloseMessageListenerTest {

    private static final String ORDER_NO = "N-1";

    @Mock
    private OrderCloseService closeService;
    @Mock
    private OrderCloseMessagePublisher publisher;

    private OrderCloseMessageListener listener;

    @BeforeEach
    void setUp() {
        listener = new OrderCloseMessageListener(closeService, publisher, new SimpleMeterRegistry());
    }

    @Test
    void shouldAckWhenClosed() {
        when(closeService.close(1, ORDER_NO)).thenReturn(CloseResult.closed());

        assertThat(listener.handle(1, ORDER_NO)).isEqualTo(ConsumeConcurrentlyStatus.CONSUME_SUCCESS);
        verifyNoInteractions(publisher);
    }

    @Test
    void shouldRepublishWhenNotDue() {
        when(closeService.close(1, ORDER_NO)).thenReturn(CloseResult.notDue(30));

        assertThat(listener.handle(1, ORDER_NO)).isEqualTo(ConsumeConcurrentlyStatus.CONSUME_SUCCESS);
        verify(publisher).publish(1, ORDER_NO, 30);
    }

    @Test
    void shouldRetryWhenLockBusy() {
        when(closeService.close(1, ORDER_NO)).thenReturn(CloseResult.retry());

        assertThat(listener.handle(1, ORDER_NO)).isEqualTo(ConsumeConcurrentlyStatus.RECONSUME_LATER);
    }

    @Test
    void shouldRetryWhenException() {
        when(closeService.close(1, ORDER_NO)).thenThrow(new IllegalStateException("db down"));

        assertThat(listener.handle(1, ORDER_NO)).isEqualTo(ConsumeConcurrentlyStatus.RECONSUME_LATER);
    }
}
