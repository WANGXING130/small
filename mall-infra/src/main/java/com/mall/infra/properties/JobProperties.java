package com.mall.infra.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Job 调度/批量/XXL-Job 配置。
 */
@ConfigurationProperties(prefix = "seckill.job")
public class JobProperties {

    /**
     * scheduling：Spring @Scheduled（默认，本地单实例）；xxl：XXL-Job 执行器。
     */
    private String mode = "scheduling";
    private Xxl xxl = new Xxl();
    /**
     * scheduling 模式下按域停用任务：切流停单体秒杀 Job 时只关 seckillEnabled，
     * 保留 payment outbox/reconcile 与普通订单关单。
     */
    private boolean seckillEnabled = true;
    private boolean paymentEnabled = true;
    private boolean normalOrderEnabled = true;
    private long closeIntervalMs = 30000;
    private int closeBatch = 200;
    private long normalCloseIntervalMs = 30000;
    private int normalCloseBatch = 200;
    private long recycleIntervalMs = 60000;
    private int recycleBatch = 50;
    private int recycleGraceSeconds = 1800;
    private long tradeReconcileIntervalMs = 60000;
    private int tradeReconcileBatch = 50;

    public String getMode() {
        return mode;
    }

    public void setMode(String mode) {
        this.mode = mode;
    }

    public Xxl getXxl() {
        return xxl;
    }

    public void setXxl(Xxl xxl) {
        this.xxl = xxl;
    }

    public boolean isSeckillEnabled() {
        return seckillEnabled;
    }

    public void setSeckillEnabled(boolean seckillEnabled) {
        this.seckillEnabled = seckillEnabled;
    }

    public boolean isPaymentEnabled() {
        return paymentEnabled;
    }

    public void setPaymentEnabled(boolean paymentEnabled) {
        this.paymentEnabled = paymentEnabled;
    }

    public boolean isNormalOrderEnabled() {
        return normalOrderEnabled;
    }

    public void setNormalOrderEnabled(boolean normalOrderEnabled) {
        this.normalOrderEnabled = normalOrderEnabled;
    }

    public long getCloseIntervalMs() {
        return closeIntervalMs;
    }

    public void setCloseIntervalMs(long closeIntervalMs) {
        this.closeIntervalMs = closeIntervalMs;
    }

    public int getCloseBatch() {
        return closeBatch;
    }

    public void setCloseBatch(int closeBatch) {
        this.closeBatch = closeBatch;
    }

    public long getNormalCloseIntervalMs() {
        return normalCloseIntervalMs;
    }

    public void setNormalCloseIntervalMs(long normalCloseIntervalMs) {
        this.normalCloseIntervalMs = normalCloseIntervalMs;
    }

    public int getNormalCloseBatch() {
        return normalCloseBatch;
    }

    public void setNormalCloseBatch(int normalCloseBatch) {
        this.normalCloseBatch = normalCloseBatch;
    }

    public long getRecycleIntervalMs() {
        return recycleIntervalMs;
    }

    public void setRecycleIntervalMs(long recycleIntervalMs) {
        this.recycleIntervalMs = recycleIntervalMs;
    }

    public int getRecycleBatch() {
        return recycleBatch;
    }

    public void setRecycleBatch(int recycleBatch) {
        this.recycleBatch = recycleBatch;
    }

    public int getRecycleGraceSeconds() {
        return recycleGraceSeconds;
    }

    public void setRecycleGraceSeconds(int recycleGraceSeconds) {
        this.recycleGraceSeconds = recycleGraceSeconds;
    }

    public long getTradeReconcileIntervalMs() {
        return tradeReconcileIntervalMs;
    }

    public void setTradeReconcileIntervalMs(long tradeReconcileIntervalMs) {
        this.tradeReconcileIntervalMs = tradeReconcileIntervalMs;
    }

    public int getTradeReconcileBatch() {
        return tradeReconcileBatch;
    }

    public void setTradeReconcileBatch(int tradeReconcileBatch) {
        this.tradeReconcileBatch = tradeReconcileBatch;
    }

    public static class Xxl {
        private String adminAddresses = "";
        private String accessToken = "";
        private String appname = "mall-job";
        private String address = "";
        private String ip = "";
        private int port = 9999;
        private String logPath = "./logs/xxl-job";
        private int logRetentionDays = 30;

        public String getAdminAddresses() {
            return adminAddresses;
        }

        public void setAdminAddresses(String adminAddresses) {
            this.adminAddresses = adminAddresses;
        }

        public String getAccessToken() {
            return accessToken;
        }

        public void setAccessToken(String accessToken) {
            this.accessToken = accessToken;
        }

        public String getAppname() {
            return appname;
        }

        public void setAppname(String appname) {
            this.appname = appname;
        }

        public String getAddress() {
            return address;
        }

        public void setAddress(String address) {
            this.address = address;
        }

        public String getIp() {
            return ip;
        }

        public void setIp(String ip) {
            this.ip = ip;
        }

        public int getPort() {
            return port;
        }

        public void setPort(int port) {
            this.port = port;
        }

        public String getLogPath() {
            return logPath;
        }

        public void setLogPath(String logPath) {
            this.logPath = logPath;
        }

        public int getLogRetentionDays() {
            return logRetentionDays;
        }

        public void setLogRetentionDays(int logRetentionDays) {
            this.logRetentionDays = logRetentionDays;
        }
    }
}
