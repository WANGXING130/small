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
    private Close close = new Close();
    private Attempt attempt = new Attempt();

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

    public Close getClose() {
        return close;
    }

    public void setClose(Close close) {
        this.close = close;
    }

    public Attempt getAttempt() {
        return attempt;
    }

    public void setAttempt(Attempt attempt) {
        this.attempt = attempt;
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
        /**
         * scheduling：Spring @Scheduled（默认，本地单实例）；xxl：XXL-Job 执行器。
         */
        private String mode = "scheduling";
        private Xxl xxl = new Xxl();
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
     * 延迟关单配置。
     */
    public static class Close {
        private boolean mqEnabled = true;
        private String normalTopic = "ORDER_CLOSE_NORMAL";
        private String seckillTopic = "ORDER_CLOSE_SECKILL";
        private String producerGroup = "order-close-producer-group";
        private String normalConsumerGroup = "order-close-normal-group";
        private String seckillConsumerGroup = "order-close-seckill-group";
        private String dlqConsumerGroup = "order-close-dlq-group";
        private int maxReconsumeTimes = 5;
        private int fallbackGraceSeconds = 60;

        public boolean isMqEnabled() {
            return mqEnabled;
        }

        public void setMqEnabled(boolean mqEnabled) {
            this.mqEnabled = mqEnabled;
        }

        public String getNormalTopic() {
            return normalTopic;
        }

        public void setNormalTopic(String normalTopic) {
            this.normalTopic = normalTopic;
        }

        public String getSeckillTopic() {
            return seckillTopic;
        }

        public void setSeckillTopic(String seckillTopic) {
            this.seckillTopic = seckillTopic;
        }

        public String getProducerGroup() {
            return producerGroup;
        }

        public void setProducerGroup(String producerGroup) {
            this.producerGroup = producerGroup;
        }

        public String getNormalConsumerGroup() {
            return normalConsumerGroup;
        }

        public void setNormalConsumerGroup(String normalConsumerGroup) {
            this.normalConsumerGroup = normalConsumerGroup;
        }

        public String getSeckillConsumerGroup() {
            return seckillConsumerGroup;
        }

        public void setSeckillConsumerGroup(String seckillConsumerGroup) {
            this.seckillConsumerGroup = seckillConsumerGroup;
        }

        public String getDlqConsumerGroup() {
            return dlqConsumerGroup;
        }

        public void setDlqConsumerGroup(String dlqConsumerGroup) {
            this.dlqConsumerGroup = dlqConsumerGroup;
        }

        public int getMaxReconsumeTimes() {
            return maxReconsumeTimes;
        }

        public void setMaxReconsumeTimes(int maxReconsumeTimes) {
            this.maxReconsumeTimes = maxReconsumeTimes;
        }

        public int getFallbackGraceSeconds() {
            return fallbackGraceSeconds;
        }

        public void setFallbackGraceSeconds(int fallbackGraceSeconds) {
            this.fallbackGraceSeconds = fallbackGraceSeconds;
        }
    }

    /**
     * 支付与对账配置。
     */
    public static class Payment {
        private long reconcileIntervalMs = 60000;
        private int reconcileBatch = 200;
        private long refundStateIntervalMs = 30000;
        private int refundStateBatch = 100;
        private int refundStateMaxAttempts = 5;
        private long refundStateBackoffSeconds = 30;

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

        public long getRefundStateIntervalMs() {
            return refundStateIntervalMs;
        }

        public void setRefundStateIntervalMs(long refundStateIntervalMs) {
            this.refundStateIntervalMs = refundStateIntervalMs;
        }

        public int getRefundStateBatch() {
            return refundStateBatch;
        }

        public void setRefundStateBatch(int refundStateBatch) {
            this.refundStateBatch = refundStateBatch;
        }

        public int getRefundStateMaxAttempts() {
            return refundStateMaxAttempts;
        }

        public void setRefundStateMaxAttempts(int refundStateMaxAttempts) {
            this.refundStateMaxAttempts = refundStateMaxAttempts;
        }

        public long getRefundStateBackoffSeconds() {
            return refundStateBackoffSeconds;
        }

        public void setRefundStateBackoffSeconds(long refundStateBackoffSeconds) {
            this.refundStateBackoffSeconds = refundStateBackoffSeconds;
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
