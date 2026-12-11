package com.mall.seckill.core.service.order;

import com.mall.seckill.core.service.base.SeckillAttemptClaimService;

import com.mall.close.event.OrderCreatedEvent;
import com.mall.seckill.core.entity.SeckillActivity;
import com.mall.seckill.core.entity.SeckillOrder;
import com.mall.seckill.core.entity.SeckillSku;
import com.mall.seckill.core.entity.SeckillStock;
import com.mall.seckill.core.exception.PermanentMessageException;
import com.mall.seckill.core.exception.StockInconsistentException;
import com.mall.infra.properties.OrderProperties;
import com.mall.seckill.core.message.SeckillOrderMessage;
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
    private final OrderProperties orderProperties;
    private final SeckillAttemptClaimService attemptClaimService;
    private final ApplicationEventPublisher eventPublisher;

    public SeckillOrderTxService(SeckillActivityRepository activityRepository,
                                 SeckillSkuRepository skuRepository,
                                 SeckillStockRepository stockRepository,
                                 SeckillOrderRepository orderRepository,
                                 StockFlowRepository flowRepository,
                                 OrderProperties orderProperties,
                                 SeckillAttemptClaimService attemptClaimService,
                                 ApplicationEventPublisher eventPublisher) {
        this.activityRepository = activityRepository;
        this.skuRepository = skuRepository;
        this.stockRepository = stockRepository;
        this.orderRepository = orderRepository;
        this.flowRepository = flowRepository;
        this.orderProperties = orderProperties;
        this.attemptClaimService = attemptClaimService;
        this.eventPublisher = eventPublisher;
    }

    /**
     * 语句级超时：JdbcTemplate 会按剩余事务时间设置 queryTimeout。
     * 单体阶段不把 innodb_lock_wait_timeout 设成全局默认，避免误伤关单/支付/对账；
     * 拆出秒杀服务后，由秒杀自己的 DataSource 设置 3s。正确性由 attempt 唯一键兜底。
     */
    @Transactional(timeout = 5)
    public SeckillOrder create(SeckillOrderMessage message, String orderNo) {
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
                .orElseThrow(() -> new PermanentMessageException(
                        "STOCK_ROW_MISSING_AFTER_DEDUCT"));

        int quantity = message.quantity();
        BigDecimal payAmount = sku.seckillPrice().multiply(BigDecimal.valueOf(quantity));
        int payTimeout = activity.payTimeoutSeconds() > 0
                ? activity.payTimeoutSeconds()
                : orderProperties.getPayTimeoutSeconds();
        LocalDateTime expireTime = LocalDateTime.now().plusSeconds(payTimeout);

        orderRepository.insert(orderNo, message.attempt(), message.activityId(), message.skuId(),
                message.userId(), quantity, sku.seckillPrice(), payAmount, expireTime);
        // 与订单同一事务抢占 ORDERED；恢复 Job 的 FAILED 抢占会与此行唯一键互斥
        attemptClaimService.claimOrdered(message.attempt(), message.activityId(),
                message.skuId(), message.userId(), orderNo);

        flowRepository.insert(message.activityId(), message.skuId(), message.attempt(), 1, quantity,
                stockAfter.stock() + quantity, stockAfter.stock(), "秒杀下单扣减");

        eventPublisher.publishEvent(new OrderCreatedEvent(orderNo,
                OrderCreatedEvent.BIZ_SECKILL, expireTime));

        return new SeckillOrder(0L, orderNo, message.attempt(), message.activityId(), message.skuId(),
                message.userId(), quantity, sku.seckillPrice(), payAmount, 0, expireTime);
    }
}
