package com.mall.trade.entity;

import java.math.BigDecimal;

public record ProductSku(long skuId, String name, BigDecimal price, int status) {
}
