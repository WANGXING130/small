package com.mall.seckill.core.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * seckill 专属配置：MQ、令牌、取消、state、锁、pending、attempt。
 * 订单/关单/支付/Job 配置已拆到 {@code com.mall.infra.properties}。
 */
@ConfigurationProperties(prefix = "seckill")
public class SeckillProperties {

    private Mq mq = new Mq();
    private Token token = new Token();
    private Cancel cancel = new Cancel();
    private State state = new State();
    private Lock lock = new Lock();
    private Pending pending = new Pending();
    private Attempt attempt = new Attempt();
    private Create create = new Create();

    public Mq getMq() {
        return mq;
    }

    public void setMq(Mq mq) {
        this.mq = mq;
    }

    public Token getToken() {
        return token;
    }

    public void setToken(Token token) {
        this.token = token;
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

    public Attempt getAttempt() {
        return attempt;
    }

    public void setAttempt(Attempt attempt) {
        this.attempt = attempt;
    }

    public Create getCreate() {
        return create;
    }

    public void setCreate(Create create) {
        this.create = create;
    }

    /**
     * 活动创建人工失败处理：卡住的创建中活动扫描配置。
     */
    public static class Create {
        private long stuckSeconds = 600;
        private long scanIntervalMs = 60000;
        private long reconcileIntervalMs = 300000;
        private int scanBatch = 100;

        public long getStuckSeconds() {
            return stuckSeconds;
        }

        public void setStuckSeconds(long stuckSeconds) {
            this.stuckSeconds = stuckSeconds;
        }

        public long getScanIntervalMs() {
            return scanIntervalMs;
        }

        public void setScanIntervalMs(long scanIntervalMs) {
            this.scanIntervalMs = scanIntervalMs;
        }

        public long getReconcileIntervalMs() {
            return reconcileIntervalMs;
        }

        public void setReconcileIntervalMs(long reconcileIntervalMs) {
            this.reconcileIntervalMs = reconcileIntervalMs;
        }

        public int getScanBatch() {
            return scanBatch;
        }

        public void setScanBatch(int scanBatch) {
            this.scanBatch = scanBatch;
        }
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
        /**
         * 必须明显大于秒杀建单事务的硬上限（连接获取 + innodb 锁等待 + 提交），
         * 否则锁会在事务提交前过期，恢复 Job 可能抢进来。
         */
        private long leaseMillis = 15000;
        /**
         * 专用锁 Redis：单节点，仅存放 seckill:lock:*，不参与库存 Lua。
         */
        private LockRedis redis = new LockRedis();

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

        public LockRedis getRedis() {
            return redis;
        }

        public void setRedis(LockRedis redis) {
            this.redis = redis;
        }

        public static class LockRedis {
            private String host = "localhost";
            private int port = 6380;
            private String password;
            private int database = 0;
            private long timeoutMillis = 2000;

            public String getHost() {
                return host;
            }

            public void setHost(String host) {
                this.host = host;
            }

            public int getPort() {
                return port;
            }

            public void setPort(int port) {
                this.port = port;
            }

            public String getPassword() {
                return password;
            }

            public void setPassword(String password) {
                this.password = password;
            }

            public int getDatabase() {
                return database;
            }

            public void setDatabase(int database) {
                this.database = database;
            }

            public long getTimeoutMillis() {
                return timeoutMillis;
            }

            public void setTimeoutMillis(long timeoutMillis) {
                this.timeoutMillis = timeoutMillis;
            }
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
        private long scanIntervalMs = 60000;
        /**
         * 单轮最多处理的 pending 数量。
         */
        private int batch = 200;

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
    }

    /**
     * seckill_attempt 抢占表的保留与清理。
     * 主清理按 activity.end_time + state.retentionHours；retentionDays 仅兜底孤儿 attempt。
     */
    public static class Attempt {
        private int retentionDays = 30;
        private int cleanBatch = 5000;
        private long cleanIntervalMs = 600_000L;
        private boolean startupCheck = true;

        public int getRetentionDays() {
            return retentionDays;
        }

        public void setRetentionDays(int retentionDays) {
            this.retentionDays = retentionDays;
        }

        public int getCleanBatch() {
            return cleanBatch;
        }

        public void setCleanBatch(int cleanBatch) {
            this.cleanBatch = cleanBatch;
        }

        public long getCleanIntervalMs() {
            return cleanIntervalMs;
        }

        public void setCleanIntervalMs(long cleanIntervalMs) {
            this.cleanIntervalMs = cleanIntervalMs;
        }

        public boolean isStartupCheck() {
            return startupCheck;
        }

        public void setStartupCheck(boolean startupCheck) {
            this.startupCheck = startupCheck;
        }
    }
}
