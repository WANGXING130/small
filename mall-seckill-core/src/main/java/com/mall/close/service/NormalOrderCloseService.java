package com.mall.close.service;

import com.mall.seckill.api.enums.OrderStatus;
import com.mall.trade.entity.NormalOrder;
import com.mall.trade.repository.NormalOrderRepository;
import com.mall.trade.service.NormalOrderCancelTxService;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Optional;

/**
 * 按单号关闭普通订单。
 */
@Service
public class NormalOrderCloseService {

    private final NormalOrderRepository orderRepository;
    private final NormalOrderCancelTxService cancelTxService;

    public NormalOrderCloseService(NormalOrderRepository orderRepository,
                                   NormalOrderCancelTxService cancelTxService) {
        this.orderRepository = orderRepository;
        this.cancelTxService = cancelTxService;
    }

    public CloseResult close(String orderNo) {
        Optional<NormalOrder> optional = orderRepository.findByOrderNo(orderNo);
        if (optional.isEmpty()
                || optional.get().status() != OrderStatus.PENDING_PAYMENT.getCode()) {
            return CloseResult.skipped();
        }
        NormalOrder order = optional.get();
        LocalDateTime now = LocalDateTime.now();
        if (order.expireTime().isAfter(now)) {
            return CloseResult.notDue(Duration.between(now, order.expireTime()).getSeconds());
        }
        return cancelTxService.cancel(order) ? CloseResult.closed() : CloseResult.skipped();
    }
}
