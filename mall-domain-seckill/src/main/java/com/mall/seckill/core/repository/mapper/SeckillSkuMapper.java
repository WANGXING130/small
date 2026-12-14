package com.mall.seckill.core.repository.mapper;

import com.mall.seckill.core.entity.SeckillSku;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.math.BigDecimal;
import java.util.List;

/**
 * 秒杀 SKU MyBatis 映射。SQL 见同包 SeckillSkuMapper.xml。
 */
@Mapper
public interface SeckillSkuMapper {

    int insert(@Param("activityId") long activityId,
               @Param("skuId") long skuId,
               @Param("seckillPrice") BigDecimal seckillPrice,
               @Param("totalStock") int totalStock,
               @Param("status") int status);

    int enableByActivity(@Param("activityId") long activityId);

    List<SeckillSku> findByActivityId(@Param("activityId") long activityId);

    SeckillSku findByActivityIdAndSkuId(@Param("activityId") long activityId,
                                        @Param("skuId") long skuId);
}
