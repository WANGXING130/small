package com.mall.trade.service;

import com.mall.close.api.CloseResult;
import com.mall.close.api.port.NormalOrderClosePort;
import com.mall.seckill.api.enums.OrderStatus;
import com.mall.trade.entity.NormalOrder;
import com.mall.trade.repository.NormalOrderRepository;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
/**
 * 按单号关闭普通订单。
 */
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "commerce.remote", name = "enabled",
        havingValue = "false", matchIfMissing = true)
public class NormalOrderCloseService implements NormalOrderClosePort {

    private final NormalOrderRepository orderRepository;
    private final NormalOrderCancelTxService cancelTxService;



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
