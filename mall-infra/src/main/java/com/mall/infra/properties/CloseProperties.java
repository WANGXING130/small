package com.mall.infra.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 延迟关单 MQ/DLQ 配置。
 */
@ConfigurationProperties(prefix = "seckill.close")
public class CloseProperties {

    private boolean mqEnabled = true;
    private String namesrv = "localhost:9876";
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

    public String getNamesrv() {
        return namesrv;
    }

    public void setNamesrv(String namesrv) {
        this.namesrv = namesrv;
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
