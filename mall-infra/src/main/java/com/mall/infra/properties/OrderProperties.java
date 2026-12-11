package com.mall.infra.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 订单支付超时等共享订单配置；保留原 seckill.order.* 前缀以兼容现有 yml。
 */
@ConfigurationProperties(prefix = "seckill.order")
public class OrderProperties {

    private int payTimeoutSeconds = 900;

    public int getPayTimeoutSeconds() {
        return payTimeoutSeconds;
    }

    public void setPayTimeoutSeconds(int payTimeoutSeconds) {
        this.payTimeoutSeconds = payTimeoutSeconds;
    }
}
