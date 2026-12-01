package com.mall.trade.service;

import com.mall.trade.entity.NormalOrder;
import com.mall.trade.repository.NormalOrderRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 普通订单超时关单：低并发，靠状态 CAS + 本地事务保证只回补一次。
 */
@Service
public class NormalOrderTimeoutService {

    private static final Logger log = LoggerFactory.getLogger(NormalOrderTimeoutService.class);

    private final NormalOrderRepository orderRepository;
    private final NormalOrderCancelTxService cancelTxService;

    public NormalOrderTimeoutService(NormalOrderRepository orderRepository,
                                     NormalOrderCancelTxService cancelTxService) {
        this.orderRepository = orderRepository;
        this.cancelTxService = cancelTxService;
    }

    public int cancelExpired(int limit) {
        List<NormalOrder> expired = orderRepository.findExpired(LocalDateTime.now(), limit);
        int cancelled = 0;
        for (NormalOrder order : expired) {
            try {
                if (cancelTxService.cancel(order)) {
                    cancelled++;
                }
            } catch (RuntimeException e) {
                log.error("cancel expired normal order failed, retry next round. orderNo={}",
                        order.orderNo(), e);
            }
        }
        return cancelled;
    }
}
