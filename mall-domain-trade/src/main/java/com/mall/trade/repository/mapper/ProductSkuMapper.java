package com.mall.trade.repository.mapper;

import com.mall.trade.entity.ProductSku;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.math.BigDecimal;

/**
 * 商品 SKU MyBatis 映射。SQL 见同包 ProductSkuMapper.xml。
 */
@Mapper
public interface ProductSkuMapper {

    int upsert(@Param("skuId") long skuId,
               @Param("name") String name,
               @Param("price") BigDecimal price);

    ProductSku findById(@Param("skuId") long skuId);
}
