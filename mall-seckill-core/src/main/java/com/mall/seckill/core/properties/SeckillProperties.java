package com.mall.seckill.core.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * DCL 配置：pending 清单 + 超时恢复 Job 负责异常路径收敛。
 */
@ConfigurationProperties(prefix = "seckill")
public class SeckillProperties {

    private Mq mq = new Mq();
    private Order order = new Order();
    private Token token = new Token();
    private Job job = new Job();
    private Cancel cancel = new Cancel();
    private State state = new State();
    private Lock lock = new Lock();
    private Pending pending = new Pending();
    private Payment payment = new Payment();

    public Mq getMq() {
        return mq;
    }

    public void setMq(Mq mq) {
        this.mq = mq;
    }

    public Order getOrder() {
        return order;
    }

    public void setOrder(Order order) {
        this.order = order;
    }

    public Token getToken() {
        return token;
    }

    public void setToken(Token token) {
        this.token = token;
    }

    public Job getJob() {
        return job;
    }

    public void setJob(Job job) {
        this.job = job;
    }

    public Cancel getCancel() {
        return cancel;
    }

    public void setCancel(Cancel cancel) {
        this.cancel = cancel;
    }

    public State getState() {
        return state;
    }

    public void setState(State state) {
        this.state = state;
    }

    public Lock getLock() {
        return lock;
    }

    public void setLock(Lock lock) {
        this.lock = lock;
    }

    public Pending getPending() {
        return pending;
    }

    public void setPending(Pending pending) {
        this.pending = pending;
    }

    public Payment getPayment() {
        return payment;
    }

    public void setPayment(Payment payment) {
        this.payment = payment;
    }

    public static class Mq {
        private boolean enabled = false;
        private boolean consumerEnabled = false;
        private String namesrv = "localhost:9876";
        private String topic = "SECKILL_ORDER_CREATE";
        private String producerGroup = "seckill-producer-group";
        private String consumerGroup = "seckill-order-consumer-group";

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public boolean isConsumerEnabled() {
            return consumerEnabled;
        }

        public void setConsumerEnabled(boolean consumerEnabled) {
            this.consumerEnabled = consumerEnabled;
        }

        public String getNamesrv() {
            return namesrv;
        }

        public void setNamesrv(String namesrv) {
            this.namesrv = namesrv;
        }

        public String getTopic() {
            return topic;
        }

        public void setTopic(String topic) {
            this.topic = topic;
        }

        public String getProducerGroup() {
            return producerGroup;
        }

        public void setProducerGroup(String producerGroup) {
            this.producerGroup = producerGroup;
        }

        public String getConsumerGroup() {
            return consumerGroup;
        }

        public void setConsumerGroup(String consumerGroup) {
            this.consumerGroup = consumerGroup;
        }
    }

    public static class Order {
        private int payTimeoutSeconds = 900;

        public int getPayTimeoutSeconds() {
            return payTimeoutSeconds;
        }

        public void setPayTimeoutSeconds(int payTimeoutSeconds) {
            this.payTimeoutSeconds = payTimeoutSeconds;
        }
    }

    public static class Token {
        private String secret = "dev-secret-change-me";
        private int ttlSeconds = 60;

        public String getSecret() {
            return secret;
        }

        public void setSecret(String secret) {
            this.secret = secret;
        }

        public int getTtlSeconds() {
            return ttlSeconds;
        }

        public void setTtlSeconds(int ttlSeconds) {
            this.ttlSeconds = ttlSeconds;
        }
    }

    public static class Job {
        private long closeIntervalMs = 30000;
        private int closeBatch = 200;
        private long normalCloseIntervalMs = 30000;
        private int normalCloseBatch = 200;
        private long recycleIntervalMs = 60000;
        private int recycleBatch = 50;
        private int recycleGraceSeconds = 1800;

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
    }

    public static class Cancel {
        private boolean releaseQuota = true;

        public boolean isReleaseQuota() {
            return releaseQuota;
        }

        public void setReleaseQuota(boolean releaseQuota) {
            this.releaseQuota = releaseQuota;
        }
    }

    public static class State {
        /**
         * state Hash / processed Set 的基础保留时间。
         */
        private int retentionHours = 72;

        public int getRetentionHours() {
            return retentionHours;
        }

        public void setRetentionHours(int retentionHours) {
            this.retentionHours = retentionHours;
        }
    }

    public static class Lock {
        private boolean enabled = true;
        private long leaseMillis = 30000;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public long getLeaseMillis() {
            return leaseMillis;
        }

        public void setLeaseMillis(long leaseMillis) {
            this.leaseMillis = leaseMillis;
        }
    }

    /**
     * 支付与对账配置。
     */
    public static class Payment {
        private String channel = "mock";
        private String mockSecret = "dev-pay-secret";
        /**
         * 回调时间戳允许的偏差，防重放。
         */
        private long callbackWindowSeconds = 300;
        private long reconcileIntervalMs = 60000;
        private int reconcileBatch = 200;

        public String getChannel() {
            return channel;
        }

        public void setChannel(String channel) {
            this.channel = channel;
        }

        public String getMockSecret() {
            return mockSecret;
        }

        public void setMockSecret(String mockSecret) {
            this.mockSecret = mockSecret;
        }

        public long getCallbackWindowSeconds() {
            return callbackWindowSeconds;
        }

        public void setCallbackWindowSeconds(long callbackWindowSeconds) {
            this.callbackWindowSeconds = callbackWindowSeconds;
        }

        public long getReconcileIntervalMs() {
            return reconcileIntervalMs;
        }

        public void setReconcileIntervalMs(long reconcileIntervalMs) {
            this.reconcileIntervalMs = reconcileIntervalMs;
        }

        public int getReconcileBatch() {
            return reconcileBatch;
        }

        public void setReconcileBatch(int reconcileBatch) {
            this.reconcileBatch = reconcileBatch;
        }
    }

    /**
     * pending 超时恢复配置。
     */
    public static class Pending {
        /**
         * 预占后超过该时间仍未结案，交给恢复 Job 处理。
         */
        private long timeoutMillis = 15000;
        /**
         * 恢复 Job 的扫描间隔。
         */
        private long scanIntervalMs = 30000;
        /**
         * 单轮最多处理的 pending 数量。
         */
        private int batch = 200;
        /**
         * 同一笔预占最多重投次数，超过后置为 FAILED 并回补库存。
         */
        private int maxRetry = 5;
        /**
         * 重投后的退避时间。
         */
        private long backoffMillis = 30000;

        public long getTimeoutMillis() {
            return timeoutMillis;
        }

        public void setTimeoutMillis(long timeoutMillis) {
            this.timeoutMillis = timeoutMillis;
        }

        public long getScanIntervalMs() {
            return scanIntervalMs;
        }

        public void setScanIntervalMs(long scanIntervalMs) {
            this.scanIntervalMs = scanIntervalMs;
        }

        public int getBatch() {
            return batch;
        }

        public void setBatch(int batch) {
            this.batch = batch;
        }

        public int getMaxRetry() {
            return maxRetry;
        }

        public void setMaxRetry(int maxRetry) {
            this.maxRetry = maxRetry;
        }

        public long getBackoffMillis() {
            return backoffMillis;
        }

        public void setBackoffMillis(long backoffMillis) {
            this.backoffMillis = backoffMillis;
        }
    }
}
