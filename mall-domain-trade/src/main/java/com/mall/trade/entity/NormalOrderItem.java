package com.mall.trade.entity;

import java.math.BigDecimal;

public record NormalOrderItem(long skuId, int quantity, BigDecimal unitPrice) {
}
