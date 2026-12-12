package com.mall.trade.repository;

import com.mall.trade.entity.NormalOrder;
import com.mall.trade.entity.NormalOrderItem;
import com.mall.trade.repository.mapper.NormalOrderMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 普通订单仓储：对外保留原 JdbcTemplate 仓储的 API，内部委托 MyBatis mapper。
 */
@Repository
@RequiredArgsConstructor
public class NormalOrderRepository {

    private final NormalOrderMapper mapper;

    public void insert(String orderNo, String clientRequestId, long userId, int source,
                       BigDecimal totalAmount, BigDecimal payAmount, int status,
                       LocalDateTime expireTime) {
        mapper.insert(orderNo, clientRequestId, userId, source, totalAmount, payAmount, status,
                expireTime);
    }

    public void insertItem(String orderNo, long skuId, int quantity, BigDecimal unitPrice) {
        mapper.insertItem(orderNo, skuId, quantity, unitPrice);
    }

    public Optional<NormalOrder> findByClientRequestId(long userId, String clientRequestId) {
        return Optional.ofNullable(mapper.findByClientRequestId(userId, clientRequestId));
    }

    /**
     * 该 SKU 是否存在待支付订单。
     */
    public boolean existsActiveBySku(long skuId) {
        return mapper.countActiveBySku(skuId) > 0;
    }

    public Optional<NormalOrder> findByOrderNo(String orderNo) {
        return Optional.ofNullable(mapper.findByOrderNo(orderNo));
    }

    public List<NormalOrderItem> findItems(String orderNo) {
        return mapper.findItems(orderNo);
    }

    public int cancel(String orderNo) {
        return mapper.cancel(orderNo);
    }

    /**
     * 渠道支付成功回调用：只要订单仍待支付就置为已支付（过期由关单 Job 决定）。
     */
    public int markPaidByPayment(String orderNo) {
        return mapper.markPaidByPayment(orderNo);
    }

    public int markRefundedByPayment(String orderNo) {
        return mapper.markRefundedByPayment(orderNo);
    }

    public List<NormalOrder> findExpired(LocalDateTime now, int limit) {
        return mapper.findExpired(now, limit);
    }
}
