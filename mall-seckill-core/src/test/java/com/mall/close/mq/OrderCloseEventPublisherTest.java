package com.mall.close.mq;

import com.mall.close.event.OrderCreatedEvent;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

class OrderCloseEventPublisherTest {

    private static final OrderCreatedEvent EVENT =
            new OrderCreatedEvent("N-1", OrderCreatedEvent.BIZ_NORMAL,
                    LocalDateTime.now().plusMinutes(15));

    @Test
    void shouldNotBlockCallerWhenPublishIsSlow() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        OrderCloseMessagePublisher slow = new OrderCloseMessagePublisher() {
            @Override
            public void publish(OrderCreatedEvent event) {
                entered.countDown();
                try {
                    release.await(2, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }

            @Override
            public void publish(int bizType, String orderNo, long delaySeconds) {
            }
        };
        ExecutorService executor = Executors.newSingleThreadExecutor();
        OrderCloseEventPublisher publisher = new OrderCloseEventPublisher(slow, executor);

        long start = System.nanoTime();
        publisher.onOrderCreated(EVENT);
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

        assertThat(elapsedMillis).isLessThan(500);
        assertThat(entered.await(1, TimeUnit.SECONDS)).isTrue();
        release.countDown();
        executor.shutdownNow();
    }

    @Test
    void shouldSwallowRejectionAfterExecutorShutdown() {
        ExecutorService executor = Executors.newSingleThreadExecutor();
        executor.shutdownNow();
        OrderCloseEventPublisher publisher = new OrderCloseEventPublisher(new OrderCloseMessagePublisher() {
            @Override
            public void publish(OrderCreatedEvent event) {
            }

            @Override
            public void publish(int bizType, String orderNo, long delaySeconds) {
            }
        }, executor);

        assertThatCode(() -> publisher.onOrderCreated(EVENT)).doesNotThrowAnyException();
    }
}
