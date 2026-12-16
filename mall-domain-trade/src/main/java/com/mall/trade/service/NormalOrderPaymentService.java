package com.mall.trade.service;

import com.mall.common.error.BizException;
import com.mall.common.error.ErrorCode;
import com.mall.payment.api.dto.PayableOrder;
import com.mall.trade.entity.NormalOrder;
import com.mall.trade.repository.NormalOrderRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/**
 * 普通订单支付内部能力：查询支付视图、标记已支付、退款并回补普通库存。
 * 供 commerce 内部 API 暴露给独立 mall-payment 服务，调用方在本地事务外调用。
 */
@Service
@RequiredArgsConstructor
public class NormalOrderPaymentService {

    public static final int BIZ_NORMAL = 1;
    private static final int STATUS_PAID = 1;
    private static final int STATUS_REFUNDED = 3;

    private final NormalOrderRepository normalOrderRepository;
    private final RefundStockService refundStockService;

    public Optional<PayableOrder> find(String orderNo) {
        return normalOrderRepository.findByOrderNo(orderNo)
                .map(order -> new PayableOrder(BIZ_NORMAL, order.orderNo(), order.userId(),
                        order.payAmount(), order.status(), order.expireTime()));
    }

    public boolean markPaid(String orderNo) {
        return normalOrderRepository.markPaidByPayment(orderNo) > 0;
    }

    /**
     * 在同一 commerce 本地事务内完成订单 1→3 CAS 与普通库存回补。
     * 订单已是已退款时幂等补做库存回补（流水唯一键防重复）并返回 true；
     * 不存在抛出 ORDER_NOT_FOUND；其余状态返回 false。
     */
    @Transactional
    public boolean refundAndRestore(String orderNo) {
        NormalOrder order = normalOrderRepository.findByOrderNo(orderNo)
                .orElseThrow(() -> new BizException(ErrorCode.ORDER_NOT_FOUND));
        if (order.status() == STATUS_REFUNDED) {
            refundStockService.restore(RefundStockService.BIZ_NORMAL, orderNo);
            return true;
        }
        if (order.status() != STATUS_PAID) {
            return false;
        }
        if (normalOrderRepository.markRefundedByPayment(orderNo) == 0) {
            return false;
        }
        refundStockService.restore(RefundStockService.BIZ_NORMAL, orderNo);
        return true;
    }

    /**
     * 秒杀退款回补普通库存；流水唯一键按 orderNo+skuId 幂等。
     */
    public void restoreSeckillRefundStock(String orderNo, long skuId, int quantity) {
        refundStockService.restoreSeckillLine(orderNo, skuId, quantity);
    }
}
