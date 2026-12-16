package com.mall.commerce.remote;

import com.mall.close.api.CloseResult;
import com.mall.close.api.port.NormalOrderClosePort;

/**
 * 切流阶段：单体 close 通过 mall-commerce 内部 API 关闭普通订单。
 */
public class HttpNormalOrderCloseAdapter implements NormalOrderClosePort {

    private final CommerceInternalClient client;

    public HttpNormalOrderCloseAdapter(CommerceInternalClient client) {
        this.client = client;
    }

    @Override
    public CloseResult close(String orderNo) {
        return client.close(orderNo);
    }
}
