package com.mall.commerce.remote;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 单体 close 调用独立 mall-commerce 内部 API 的配置。
 */
@ConfigurationProperties(prefix = "commerce.remote")
public class CommerceRemoteProperties {

    private boolean enabled = false;
    private String baseUrl = "http://localhost:8084";
    private int connectTimeoutMs = 2000;
    private int readTimeoutMs = 5000;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public int getConnectTimeoutMs() {
        return connectTimeoutMs;
    }

    public void setConnectTimeoutMs(int connectTimeoutMs) {
        this.connectTimeoutMs = connectTimeoutMs;
    }

    public int getReadTimeoutMs() {
        return readTimeoutMs;
    }

    public void setReadTimeoutMs(int readTimeoutMs) {
        this.readTimeoutMs = readTimeoutMs;
    }
}
