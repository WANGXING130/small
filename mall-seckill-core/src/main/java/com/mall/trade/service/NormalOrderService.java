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
import com.mall.trade.exception.DuplicateClientRequestException;
import com.mall.trade.repository.NormalOrderRepository;
import com.mall.trade.repository.ProductSkuRepository;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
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
        String clientRequestId = normalizeClientRequestId(request.clientRequestId());
        List<NormalOrderItemRequest> requests = validateItems(request.items());

        Optional<NormalOrder> existing = orderRepository.findByClientRequestId(userId, clientRequestId);
        if (existing.isPresent()) {
            return replay(existing.get(), requests);
        }

        List<NormalOrderItem> items = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        for (NormalOrderItemRequest item : requests) {
            ProductSku sku = productSkuRepository.findById(item.skuId())
                    .filter(value -> value.status() == 1)
                    .orElseThrow(() -> new BizException(ErrorCode.SKU_NOT_FOUND));
            total = total.add(sku.price().multiply(BigDecimal.valueOf(item.quantity())));
            items.add(new NormalOrderItem(sku.skuId(), item.quantity(), sku.price()));
        }

        String orderNo = orderNoGenerator.next();
        // 固定按 skuId 升序加锁，避免多 SKU 订单交叉加锁死锁
        for (NormalOrderItem item : sortedBySkuId(items)) {
            inventoryStockService.deductForOrder(item.skuId(), item.quantity(), orderNo);
        }

        LocalDateTime expireTime = LocalDateTime.now()
                .plusSeconds(properties.getOrder().getPayTimeoutSeconds());
        try {
            orderRepository.insert(orderNo, clientRequestId, userId, 1, total, total,
                    OrderStatus.PENDING_PAYMENT.getCode(), expireTime);
        } catch (DuplicateKeyException e) {
            // 并发同 (userId, clientRequestId)：当前事务必须回滚（已扣库存），
            // 由 controller 在新事务中读取已提交的订单返回。
            throw new DuplicateClientRequestException(userId, clientRequestId);
        }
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

    /**
     * 并发重复请求撞唯一键后，在新连接中查询已提交的幂等结果，并校验请求体一致。
     */
    public Optional<NormalOrderResponse> findByIdempotencyKey(long userId, String clientRequestId,
                                                              List<NormalOrderItemRequest> requested) {
        String normalized = normalizeClientRequestId(clientRequestId);
        List<NormalOrderItemRequest> requests = validateItems(requested);
        return orderRepository.findByClientRequestId(userId, normalized)
                .map(order -> replay(order, requests));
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
        for (NormalOrderItem item : sortedBySkuId(items)) {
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
        if (!order.expireTime().isAfter(LocalDateTime.now())) {
            throw new BizException(ErrorCode.ORDER_STATUS_ILLEGAL, "订单已超时，无法支付");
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

    /**
     * 幂等重放：返回原订单，但请求的 SKU/数量必须与已落库订单一致。
     */
    private NormalOrderResponse replay(NormalOrder order, List<NormalOrderItemRequest> requested) {
        List<NormalOrderItem> existingItems = orderRepository.findItems(order.orderNo());
        if (!sameSkuAndQuantity(existingItems, requested)) {
            throw new BizException(ErrorCode.IDEMPOTENCY_CONFLICT);
        }
        return toResponse(order, existingItems, OrderStatus.fromCode(order.status()));
    }

    /**
     * 多行库存操作统一按 skuId 升序，保证并发事务的加锁顺序一致。
     */
    private static List<NormalOrderItem> sortedBySkuId(List<NormalOrderItem> items) {
        return items.stream()
                .sorted(Comparator.comparingLong(NormalOrderItem::skuId))
                .toList();
    }

    private static boolean sameSkuAndQuantity(List<NormalOrderItem> existingItems,
                                              List<NormalOrderItemRequest> requested) {
        if (existingItems.size() != requested.size()) {
            return false;
        }
        Map<Long, Integer> quantityBySku = new HashMap<>();
        for (NormalOrderItem item : existingItems) {
            quantityBySku.put(item.skuId(), item.quantity());
        }
        for (NormalOrderItemRequest item : requested) {
            Integer quantity = quantityBySku.remove(item.skuId());
            if (quantity == null || quantity.intValue() != item.quantity().intValue()) {
                return false;
            }
        }
        return quantityBySku.isEmpty();
    }

    private static String normalizeClientRequestId(String clientRequestId) {
        if (clientRequestId == null || clientRequestId.isBlank()) {
            throw new BizException(ErrorCode.PARAM_ERROR, "clientRequestId 不能为空");
        }
        String normalized = clientRequestId.trim();
        if (normalized.length() > 64) {
            throw new BizException(ErrorCode.PARAM_ERROR, "clientRequestId 不能超过 64 个字符");
        }
        return normalized;
    }

    private static List<NormalOrderItemRequest> validateItems(List<NormalOrderItemRequest> requests) {
        if (requests == null || requests.isEmpty()) {
            throw new BizException(ErrorCode.PARAM_ERROR, "至少选择一个商品");
        }
        if (requests.size() > 100) {
            throw new BizException(ErrorCode.PARAM_ERROR, "单次最多 100 个 SKU");
        }
        Set<Long> seen = new HashSet<>();
        for (NormalOrderItemRequest item : requests) {
            if (item == null || item.skuId() == null) {
                throw new BizException(ErrorCode.PARAM_ERROR, "skuId 不能为空");
            }
            if (item.quantity() == null || item.quantity() <= 0) {
                throw new BizException(ErrorCode.PARAM_ERROR, "购买数量必须大于 0");
            }
            if (item.quantity() > 9999) {
                throw new BizException(ErrorCode.PARAM_ERROR, "quantity 不能超过 9999");
            }
            if (!seen.add(item.skuId())) {
                throw new BizException(ErrorCode.PARAM_ERROR, "同一 SKU 不能重复");
            }
        }
        return requests;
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
