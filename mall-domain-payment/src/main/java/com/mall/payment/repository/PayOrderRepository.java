package com.mall.payment.repository;

import com.mall.payment.entity.PayOrder;
import com.mall.payment.repository.mapper.PayOrderMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

/**
 * 支付记录仓储：保持仓储 API 不变，内部委托 MyBatis mapper。
 */
@Repository
@RequiredArgsConstructor
public class PayOrderRepository {

    private final PayOrderMapper mapper;

    public void insert(String payNo, int bizType, String orderNo, long userId, BigDecimal amount) {
        mapper.insert(payNo, bizType, orderNo, userId, amount);
    }

    public Optional<PayOrder> findByPayNo(String payNo) {
        return Optional.ofNullable(mapper.findByPayNo(payNo));
    }

    /**
     * 退款前锁支付行：并发退款时后到的事务能看到前一个事务提交后的状态和退款记录。
     */
    public Optional<PayOrder> findByPayNoForUpdate(String payNo) {
        return Optional.ofNullable(mapper.findByPayNoForUpdate(payNo));
    }

    /**
     * 同一业务订单的支付记录（唯一键保证只有一条）。
     */
    public Optional<PayOrder> findByBizOrder(int bizType, String orderNo) {
        return Optional.ofNullable(mapper.findByBizOrder(bizType, orderNo));
    }

    public int markPaid(String payNo) {
        return mapper.markPaid(payNo);
    }

    public int markRefunded(String payNo) {
        return mapper.markRefunded(payNo);
    }

    public int markClosed(String payNo) {
        return mapper.markClosed(payNo);
    }

    /**
     * 对账游标分页：按 id 递增扫描，避免固定扫描前 N 条导致饥饿。
     */
    public List<PayOrder> findPendingAfter(long afterId, int limit) {
        return mapper.findPendingAfter(afterId, limit);
    }

    public List<PayOrder> findPaidAfter(long afterId, int limit) {
        return mapper.findPaidAfter(afterId, limit);
    }
}
