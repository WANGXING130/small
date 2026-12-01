package com.mall.seckill.core.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * DCL 简化版配置：无 pending 补偿、无自动回滚、无锁等待。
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
}
