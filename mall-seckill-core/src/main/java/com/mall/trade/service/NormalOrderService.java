package com.mall.trade.service;

import com.mall.common.error.BizException;
import com.mall.common.error.ErrorCode;
import com.mall.seckill.api.enums.OrderStatus;
import com.mall.seckill.core.properties.SeckillProperties;
import com.mall.trade.api.dto.CreateNormalOrderRequest;
import com.mall.trade.api.dto.NormalOrderItemRequest;
import com.mall.trade.api.dto.NormalOrderItemResponse;
import com.mall.trade.api.dto.NormalOrderResponse;
import com.mall.trade.entity.NormalOrder;
import com.mall.trade.entity.NormalOrderItem;
import com.mall.trade.entity.ProductSku;
import com.mall.trade.repository.NormalOrderRepository;
import com.mall.trade.repository.ProductSkuRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * 普通下单：低并发，本地事务 + 条件扣减；订单与库存同库。
 */
@Service
public class NormalOrderService {

    private final ProductSkuRepository productSkuRepository;
    private final InventoryStockService inventoryStockService;
    private final NormalOrderRepository orderRepository;
    private final TradeOrderNoGenerator orderNoGenerator;
    private final SeckillProperties properties;

    public NormalOrderService(ProductSkuRepository productSkuRepository,
                              InventoryStockService inventoryStockService,
                              NormalOrderRepository orderRepository,
                              TradeOrderNoGenerator orderNoGenerator,
                              SeckillProperties properties) {
        this.productSkuRepository = productSkuRepository;
        this.inventoryStockService = inventoryStockService;
        this.orderRepository = orderRepository;
        this.orderNoGenerator = orderNoGenerator;
        this.properties = properties;
    }

    @Transactional
    public NormalOrderResponse create(long userId, CreateNormalOrderRequest request) {
        String clientRequestId = request.clientRequestId();
        if (clientRequestId == null || clientRequestId.isBlank()) {
            throw new BizException(ErrorCode.PARAM_ERROR, "clientRequestId 不能为空");
        }
        List<NormalOrderItemRequest> requests = request.items();
        if (requests == null || requests.isEmpty()) {
            throw new BizException(ErrorCode.PARAM_ERROR, "至少选择一个商品");
        }

        Optional<NormalOrder> existing = orderRepository.findByClientRequestId(clientRequestId);
        if (existing.isPresent()) {
            return toResponse(existing.get(), orderRepository.findItems(existing.get().orderNo()),
                    OrderStatus.fromCode(existing.get().status()));
        }

        Set<Long> seen = new HashSet<>();
        List<NormalOrderItem> items = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        for (NormalOrderItemRequest item : requests) {
            if (item.quantity() == null || item.quantity() <= 0) {
                throw new BizException(ErrorCode.PARAM_ERROR, "购买数量必须大于 0");
            }
            if (!seen.add(item.skuId())) {
                throw new BizException(ErrorCode.PARAM_ERROR, "同一 SKU 不能重复");
            }
            ProductSku sku = productSkuRepository.findById(item.skuId())
                    .filter(value -> value.status() == 1)
                    .orElseThrow(() -> new BizException(ErrorCode.SKU_NOT_FOUND));
            total = total.add(sku.price().multiply(BigDecimal.valueOf(item.quantity())));
            items.add(new NormalOrderItem(sku.skuId(), item.quantity(), sku.price()));
        }

        String orderNo = orderNoGenerator.next();
        for (NormalOrderItem item : items) {
            inventoryStockService.deductForOrder(item.skuId(), item.quantity(), orderNo);
        }

        LocalDateTime expireTime = LocalDateTime.now()
                .plusSeconds(properties.getOrder().getPayTimeoutSeconds());
        orderRepository.insert(orderNo, clientRequestId, userId, 1, total, total,
                OrderStatus.PENDING_PAYMENT.getCode(), expireTime);
        for (NormalOrderItem item : items) {
            orderRepository.insertItem(orderNo, item.skuId(), item.quantity(), item.unitPrice());
        }

        NormalOrder order = new NormalOrder(0L, orderNo, clientRequestId, userId, 1, total, total,
                OrderStatus.PENDING_PAYMENT.getCode(), expireTime);
        return toResponse(order, items, OrderStatus.PENDING_PAYMENT);
    }

    public NormalOrderResponse query(long userId, String orderNo) {
        NormalOrder order = orderRepository.findByOrderNo(orderNo)
                .filter(value -> value.userId() == userId)
                .orElseThrow(() -> new BizException(ErrorCode.ORDER_NOT_FOUND));
        return toResponse(order, orderRepository.findItems(orderNo),
                OrderStatus.fromCode(order.status()));
    }

    @Transactional
    public NormalOrderResponse cancel(long userId, String orderNo) {
        NormalOrder order = orderRepository.findByOrderNo(orderNo)
                .filter(value -> value.userId() == userId)
                .orElseThrow(() -> new BizException(ErrorCode.ORDER_NOT_FOUND));

        if (order.status() == OrderStatus.CANCELLED.getCode()) {
            return toResponse(order, orderRepository.findItems(orderNo), OrderStatus.CANCELLED);
        }
        if (order.status() != OrderStatus.PENDING_PAYMENT.getCode()) {
            throw new BizException(ErrorCode.ORDER_STATUS_ILLEGAL, "只有待支付订单可以取消");
        }

        int rows = orderRepository.cancel(orderNo);
        if (rows == 0) {
            NormalOrder latest = orderRepository.findByOrderNo(orderNo)
                    .orElseThrow(() -> new BizException(ErrorCode.ORDER_NOT_FOUND));
            if (latest.status() == OrderStatus.CANCELLED.getCode()) {
                return toResponse(latest, orderRepository.findItems(orderNo), OrderStatus.CANCELLED);
            }
            throw new BizException(ErrorCode.ORDER_STATUS_ILLEGAL, "订单状态已变化");
        }

        List<NormalOrderItem> items = orderRepository.findItems(orderNo);
        for (NormalOrderItem item : items) {
            inventoryStockService.restoreForOrder(item.skuId(), item.quantity(), orderNo);
        }
        return toResponse(order, items, OrderStatus.CANCELLED);
    }

    /**
     * 本地演示用支付：只做状态 CAS，不接真实支付渠道。
     */
    @Transactional
    public NormalOrderResponse pay(long userId, String orderNo) {
        NormalOrder order = orderRepository.findByOrderNo(orderNo)
                .filter(value -> value.userId() == userId)
                .orElseThrow(() -> new BizException(ErrorCode.ORDER_NOT_FOUND));

        if (order.status() == OrderStatus.PAID.getCode()) {
            return toResponse(order, orderRepository.findItems(orderNo), OrderStatus.PAID);
        }
        if (order.status() != OrderStatus.PENDING_PAYMENT.getCode()) {
            throw new BizException(ErrorCode.ORDER_STATUS_ILLEGAL, "只有待支付订单可以支付");
        }
        int rows = orderRepository.markPaid(orderNo);
        if (rows == 0) {
            NormalOrder latest = orderRepository.findByOrderNo(orderNo)
                    .orElseThrow(() -> new BizException(ErrorCode.ORDER_NOT_FOUND));
            if (latest.status() == OrderStatus.PAID.getCode()) {
                return toResponse(latest, orderRepository.findItems(orderNo), OrderStatus.PAID);
            }
            throw new BizException(ErrorCode.ORDER_STATUS_ILLEGAL, "订单状态已变化");
        }
        return toResponse(order, orderRepository.findItems(orderNo), OrderStatus.PAID);
    }

    private NormalOrderResponse toResponse(NormalOrder order, List<NormalOrderItem> items,
                                           OrderStatus status) {
        List<NormalOrderItemResponse> itemResponses = items.stream()
                .map(item -> new NormalOrderItemResponse(item.skuId(), item.quantity(), item.unitPrice()))
                .toList();
        return new NormalOrderResponse(order.orderNo(), status.name(), order.totalAmount(),
                order.payAmount(), order.expireTime(), itemResponses);
    }
}
