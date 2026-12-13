package com.mall.close.api.port;

import com.mall.close.api.CloseResult;

/**
 * 普通订单关单端口，由 trade 域实现；close 域只依赖本接口。
 */
public interface NormalOrderClosePort {

    CloseResult close(String orderNo);
}
