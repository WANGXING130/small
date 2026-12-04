package com.mall.close.mq;

import com.mall.close.event.OrderCreatedEvent;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * 订单事务提交后投递延迟关单消息。
 *
 * <p>投递放到独立单线程执行，避免 broker 抖动时阻塞下单响应，
 * 也避免秒杀链路在持有用户+SKU 锁时等待 MQ 发送。发送失败由兜底 Job 关闭。</p>
 */
@Component
public class OrderCloseEventPublisher {

    private static final Logger log = LoggerFactory.getLogger(OrderCloseEventPublisher.class);
    private static final int QUEUE_CAPACITY = 1000;

    private final OrderCloseMessagePublisher publisher;
    private final ExecutorService executor;

    @Autowired
    public OrderCloseEventPublisher(OrderCloseMessagePublisher publisher) {
        this(publisher, new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(QUEUE_CAPACITY),
                runnable -> {
                    Thread thread = new Thread(runnable, "order-close-publish");
                    thread.setDaemon(true);
                    return thread;
                }));
    }

    OrderCloseEventPublisher(OrderCloseMessagePublisher publisher, ExecutorService executor) {
        this.publisher = publisher;
        this.executor = executor;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onOrderCreated(OrderCreatedEvent event) {
        try {
            executor.execute(() -> {
                try {
                    publisher.publish(event);
                } catch (RuntimeException e) {
                    log.error("publish order close message failed, fallback job will close. orderNo={}",
                            event.orderNo(), e);
                }
            });
        } catch (RejectedExecutionException e) {
            // 队列满或应用关闭中：不阻塞业务，由兜底 Job 关闭
            log.error("order close publish rejected, fallback job will close. orderNo={}",
                    event.orderNo(), e);
        }
    }

    @PreDestroy
    public void destroy() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(3, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
