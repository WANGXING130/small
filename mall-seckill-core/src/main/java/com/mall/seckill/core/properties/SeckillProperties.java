package com.mall.seckill.core.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "seckill")
public class SeckillProperties {

    private Mq mq = new Mq();
    private Order order = new Order();
    private Pending pending = new Pending();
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

    public Pending getPending() {
        return pending;
    }

    public void setPending(Pending pending) {
        this.pending = pending;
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

    public static class Pending {
        private int staleSeconds = 120;
        private int rollbackSeconds = 600;
        private int scanBatch = 200;
        /**
         * 默认关闭基于时间的自动回滚：消费者长时间不可用时，消息可能仍在队列中，
         * 先回滚后消费会造成 DB 已建单但 Redis 库存已恢复的漂移。确认死信/人工核查后再回滚。
         */
        private boolean autoRollbackEnabled = false;

        public int getStaleSeconds() {
            return staleSeconds;
        }

        public void setStaleSeconds(int staleSeconds) {
            this.staleSeconds = staleSeconds;
        }

        public int getRollbackSeconds() {
            return rollbackSeconds;
        }

        public void setRollbackSeconds(int rollbackSeconds) {
            this.rollbackSeconds = rollbackSeconds;
        }

        public int getScanBatch() {
            return scanBatch;
        }

        public void setScanBatch(int scanBatch) {
            this.scanBatch = scanBatch;
        }

        public boolean isAutoRollbackEnabled() {
            return autoRollbackEnabled;
        }

        public void setAutoRollbackEnabled(boolean autoRollbackEnabled) {
            this.autoRollbackEnabled = autoRollbackEnabled;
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
        private long compensationIntervalMs = 60000;
        private int closeBatch = 200;

        public long getCloseIntervalMs() {
            return closeIntervalMs;
        }

        public void setCloseIntervalMs(long closeIntervalMs) {
            this.closeIntervalMs = closeIntervalMs;
        }

        public long getCompensationIntervalMs() {
            return compensationIntervalMs;
        }

        public void setCompensationIntervalMs(long compensationIntervalMs) {
            this.compensationIntervalMs = compensationIntervalMs;
        }

        public int getCloseBatch() {
            return closeBatch;
        }

        public void setCloseBatch(int closeBatch) {
            this.closeBatch = closeBatch;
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
         * 状态 Hash 的 TTL = 活动结束 + 该小时数，必须大于 MQ 消息保留时间，避免状态过期后旧消息二次消费。
         */
        private int retentionHours = 72;

        /**
         * processed attempt Set 的 TTL。Set 只是去重优化，但为了覆盖 MQ/DLQ 的迟到消息，
         * 应不小于消息最大生命周期。
         */
        private int processedSetTtlHours = 168;

        public int getRetentionHours() {
            return retentionHours;
        }

        public void setRetentionHours(int retentionHours) {
            this.retentionHours = retentionHours;
        }

        public int getProcessedSetTtlHours() {
            return processedSetTtlHours;
        }

        public void setProcessedSetTtlHours(int processedSetTtlHours) {
            this.processedSetTtlHours = processedSetTtlHours;
        }
    }

    public static class Lock {
        private boolean enabled = true;
        private long leaseMillis = 5000;
        private long waitMillis = 200;
        private long retryIntervalMillis = 20;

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

        public long getWaitMillis() {
            return waitMillis;
        }

        public void setWaitMillis(long waitMillis) {
            this.waitMillis = waitMillis;
        }

        public long getRetryIntervalMillis() {
            return retryIntervalMillis;
        }

        public void setRetryIntervalMillis(long retryIntervalMillis) {
            this.retryIntervalMillis = retryIntervalMillis;
        }
    }
}
