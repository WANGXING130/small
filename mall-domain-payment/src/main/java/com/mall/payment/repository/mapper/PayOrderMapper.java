package com.mall.payment.repository.mapper;

import com.mall.payment.entity.PayOrder;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.math.BigDecimal;
import java.util.List;

/**
 * 支付记录 MyBatis 映射。SQL 见同包 PayOrderMapper.xml。
 */
@Mapper
public interface PayOrderMapper {

    int insert(@Param("payNo") String payNo,
               @Param("bizType") int bizType,
               @Param("orderNo") String orderNo,
               @Param("userId") long userId,
               @Param("amount") BigDecimal amount);

    PayOrder findByPayNo(@Param("payNo") String payNo);

    PayOrder findByPayNoForUpdate(@Param("payNo") String payNo);

    PayOrder findByBizOrder(@Param("bizType") int bizType, @Param("orderNo") String orderNo);

    int markPaid(@Param("payNo") String payNo);

    int markRefunded(@Param("payNo") String payNo);

    int markClosed(@Param("payNo") String payNo);

    List<PayOrder> findPendingAfter(@Param("afterId") long afterId, @Param("limit") int limit);

    List<PayOrder> findPaidAfter(@Param("afterId") long afterId, @Param("limit") int limit);
}
