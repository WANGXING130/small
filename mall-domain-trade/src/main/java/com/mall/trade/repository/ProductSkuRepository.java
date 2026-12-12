package com.mall.trade.repository;

import com.mall.trade.entity.ProductSku;
import com.mall.trade.repository.mapper.ProductSkuMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.util.Optional;

/**
 * 商品 SKU 仓储：对外保留原 JdbcTemplate 仓储的 API，内部委托 MyBatis mapper。
 */
@Repository
@RequiredArgsConstructor
public class ProductSkuRepository {

    private final ProductSkuMapper mapper;

    /**
     * 初始化 SKU：已存在时只更新名称/价格，不覆盖 status，避免把已下架商品重新上架。
     */
    public void upsert(long skuId, String name, BigDecimal price) {
        mapper.upsert(skuId, name, price);
    }

    public Optional<ProductSku> findById(long skuId) {
        return Optional.ofNullable(mapper.findById(skuId));
    }
}
