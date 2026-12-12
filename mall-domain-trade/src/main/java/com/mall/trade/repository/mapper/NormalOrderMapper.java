package com.mall.trade.repository.mapper;

import com.mall.trade.entity.NormalOrder;
import com.mall.trade.entity.NormalOrderItem;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 普通订单 MyBatis 映射。SQL 见同包 NormalOrderMapper.xml。
 */
@Mapper
public interface NormalOrderMapper {

    int insert(@Param("orderNo") String orderNo,
               @Param("clientRequestId") String clientRequestId,
               @Param("userId") long userId,
               @Param("source") int source,
               @Param("totalAmount") BigDecimal totalAmount,
               @Param("payAmount") BigDecimal payAmount,
               @Param("status") int status,
               @Param("expireTime") LocalDateTime expireTime);

    int insertItem(@Param("orderNo") String orderNo,
                   @Param("skuId") long skuId,
                   @Param("quantity") int quantity,
                   @Param("unitPrice") BigDecimal unitPrice);

    NormalOrder findByClientRequestId(@Param("userId") long userId,
                                      @Param("clientRequestId") String clientRequestId);

    int countActiveBySku(@Param("skuId") long skuId);

    NormalOrder findByOrderNo(@Param("orderNo") String orderNo);

    List<NormalOrderItem> findItems(@Param("orderNo") String orderNo);

    int cancel(@Param("orderNo") String orderNo);

    int markPaidByPayment(@Param("orderNo") String orderNo);

    int markRefundedByPayment(@Param("orderNo") String orderNo);

    List<NormalOrder> findExpired(@Param("now") LocalDateTime now, @Param("limit") int limit);
}
