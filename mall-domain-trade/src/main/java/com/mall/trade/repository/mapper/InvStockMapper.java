package com.mall.trade.repository.mapper;

import com.mall.trade.entity.InvStock;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 普通库存 MyBatis 映射。SQL 见同包 InvStockMapper.xml。
 */
@Mapper
public interface InvStockMapper {

    int setStock(@Param("skuId") long skuId, @Param("stock") int stock);

    int ensureStock(@Param("skuId") long skuId, @Param("stock") int stock);

    InvStock find(@Param("skuId") long skuId);

    InvStock findForUpdate(@Param("skuId") long skuId);

    int deduct(@Param("skuId") long skuId, @Param("quantity") int quantity);

    int restore(@Param("skuId") long skuId, @Param("quantity") int quantity);
}
