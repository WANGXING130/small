package com.mall.seckill.core.service;

import com.mall.close.event.OrderCreatedEvent;
import com.mall.seckill.core.entity.SeckillActivity;
import com.mall.seckill.core.entity.SeckillOrder;
import com.mall.seckill.core.entity.SeckillSku;
import com.mall.seckill.core.entity.SeckillStock;
import com.mall.seckill.core.exception.PermanentMessageException;
import com.mall.seckill.core.exception.StockInconsistentException;
import com.mall.seckill.core.mq.SeckillOrderMessage;
import com.mall.seckill.core.properties.SeckillProperties;
import com.mall.seckill.core.repository.SeckillActivityRepository;
import com.mall.seckill.core.repository.SeckillOrderRepository;
import com.mall.seckill.core.repository.SeckillSkuRepository;
import com.mall.seckill.core.repository.SeckillStockRepository;
import com.mall.seckill.core.repository.StockFlowRepository;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Optional;

/**
 * 秒杀建单事务：DB 条件扣减 + 建单 + 流水，必须在同一本地事务内完成。
 */
@Service
public class SeckillOrderTxService {

    private final SeckillActivityRepository activityRepository;
    private final SeckillSkuRepository skuRepository;
    private final SeckillStockRepository stockRepository;
    private final SeckillOrderRepository orderRepository;
    private final StockFlowRepository flowRepository;
    private final OrderNoGenerator orderNoGenerator;
    private final SeckillProperties properties;
    private final ApplicationEventPublisher eventPublisher;

    public SeckillOrderTxService(SeckillActivityRepository activityRepository,
                                 SeckillSkuRepository skuRepository,
                                 SeckillStockRepository stockRepository,
                                 SeckillOrderRepository orderRepository,
                                 StockFlowRepository flowRepository,
                                 OrderNoGenerator orderNoGenerator,
                                 SeckillProperties properties,
                                 ApplicationEventPublisher eventPublisher) {
        this.activityRepository = activityRepository;
        this.skuRepository = skuRepository;
        this.stockRepository = stockRepository;
        this.orderRepository = orderRepository;
        this.flowRepository = flowRepository;
        this.orderNoGenerator = orderNoGenerator;
        this.properties = properties;
        this.eventPublisher = eventPublisher;
    }

    @Transactional
    public SeckillOrder create(SeckillOrderMessage message) {
        Optional<SeckillOrder> byAttempt = orderRepository.findByAttemptId(message.attempt());
        if (byAttempt.isPresent()) {
            return byAttempt.get();
        }
        Optional<SeckillOrder> byUser = orderRepository.findByActivitySkuUser(
                message.activityId(), message.skuId(), message.userId());
        if (byUser.isPresent()) {
            return byUser.get();
        }

        SeckillSku sku = skuRepository.findByActivityIdAndSkuId(message.activityId(), message.skuId())
                .orElseThrow(() -> new PermanentMessageException("SKU_NOT_FOUND"));
        SeckillActivity activity = activityRepository.findById(message.activityId())
                .orElseThrow(() -> new PermanentMessageException("ACTIVITY_NOT_FOUND"));

        int rows = stockRepository.deduct(message.activityId(), message.skuId(), message.quantity());
        if (rows == 0) {
            throw new StockInconsistentException("DB stock insufficient for activityId="
                    + message.activityId() + ", skuId=" + message.skuId());
        }

        SeckillStock stockAfter = stockRepository.find(message.activityId(), message.skuId())
                .orElseThrow(() -> new IllegalStateException("stock row missing after deduct"));

        int quantity = message.quantity();
        String orderNo = orderNoGenerator.next();
        BigDecimal payAmount = sku.seckillPrice().multiply(BigDecimal.valueOf(quantity));
        int payTimeout = activity.payTimeoutSeconds() > 0
                ? activity.payTimeoutSeconds()
                : properties.getOrder().getPayTimeoutSeconds();
        LocalDateTime expireTime = LocalDateTime.now().plusSeconds(payTimeout);

        orderRepository.insert(orderNo, message.attempt(), message.activityId(), message.skuId(),
                message.userId(), quantity, sku.seckillPrice(), payAmount, expireTime);

        flowRepository.insert(message.activityId(), message.skuId(), message.attempt(), 1, quantity,
                stockAfter.stock() + quantity, stockAfter.stock(), "秒杀下单扣减");

        eventPublisher.publishEvent(new OrderCreatedEvent(orderNo,
                OrderCreatedEvent.BIZ_SECKILL, expireTime));

        return new SeckillOrder(0L, orderNo, message.attempt(), message.activityId(), message.skuId(),
                message.userId(), quantity, sku.seckillPrice(), payAmount, 0, expireTime);
    }
}
