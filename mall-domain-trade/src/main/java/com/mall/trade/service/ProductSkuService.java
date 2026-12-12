package com.mall.trade.service;

import com.mall.common.error.BizException;
import com.mall.common.error.ErrorCode;
import com.mall.trade.repository.ProductSkuRepository;
import org.springframework.stereotype.Service;

/**
 * 商品 SKU 查询/校验，供其他域通过 service 访问，避免直接依赖 trade.repository。
 */
@Service
public class ProductSkuService {

    private final ProductSkuRepository productSkuRepository;

    public ProductSkuService(ProductSkuRepository productSkuRepository) {
        this.productSkuRepository = productSkuRepository;
    }

    /**
     * 商品必须存在且上架，否则抛 SKU_NOT_FOUND。
     */
    public void requireOnSale(long skuId) {
        productSkuRepository.findById(skuId)
                .filter(sku -> sku.status() == 1)
                .orElseThrow(() -> new BizException(ErrorCode.SKU_NOT_FOUND,
                        "商品不存在或已下架: " + skuId));
    }
}
