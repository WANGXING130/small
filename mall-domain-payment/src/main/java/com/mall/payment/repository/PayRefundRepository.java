package com.mall.payment.repository;

import com.mall.payment.entity.PayRefund;
import com.mall.payment.repository.mapper.PayRefundMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.util.Optional;

/**
 * 退款记录仓储：对外保留原 JdbcTemplate 仓储的 API，内部委托 MyBatis mapper。
 */
@Repository
@RequiredArgsConstructor
public class PayRefundRepository {

    private final PayRefundMapper mapper;

    public void insert(String refundNo, String payNo, int bizType, String orderNo, long userId,
                       BigDecimal amount, String reason) {
        mapper.insert(refundNo, payNo, bizType, orderNo, userId, amount, reason);
    }

    public Optional<PayRefund> findByPayNo(String payNo) {
        return Optional.ofNullable(mapper.findByPayNo(payNo));
    }
}
