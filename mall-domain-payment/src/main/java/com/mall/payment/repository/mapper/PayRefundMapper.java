package com.mall.payment.repository.mapper;

import com.mall.payment.entity.PayRefund;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.math.BigDecimal;

/**
 * 退款记录 MyBatis 映射。SQL 见同包 PayRefundMapper.xml。
 */
@Mapper
public interface PayRefundMapper {

    int insert(@Param("refundNo") String refundNo,
               @Param("payNo") String payNo,
               @Param("bizType") int bizType,
               @Param("orderNo") String orderNo,
               @Param("userId") long userId,
               @Param("amount") BigDecimal amount,
               @Param("reason") String reason);

    PayRefund findByPayNo(@Param("payNo") String payNo);
}
