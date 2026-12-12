package com.mall.seckill.core.repository.mapper;

import com.mall.seckill.core.entity.SeckillStock;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 秒杀库存 MyBatis 映射。SQL 见同包 SeckillStockMapper.xml。
 */
@Mapper
public interface SeckillStockMapper {

    int insert(@Param("activityId") long activityId,
               @Param("skuId") long skuId,
               @Param("stock") int stock);

    SeckillStock find(@Param("activityId") long activityId, @Param("skuId") long skuId);

    int deduct(@Param("activityId") long activityId,
               @Param("skuId") long skuId,
               @Param("quantity") int quantity);

    int restore(@Param("activityId") long activityId,
                @Param("skuId") long skuId,
                @Param("quantity") int quantity);

    SeckillStock findForUpdate(@Param("activityId") long activityId, @Param("skuId") long skuId);

    List<SeckillStock> findAllForUpdate(@Param("activityId") long activityId);

    int clearStock(@Param("activityId") long activityId, @Param("skuId") long skuId);
}
