package com.mall.job;

import com.mall.infra.properties.JobProperties;
import com.xxl.job.core.executor.impl.XxlJobSpringExecutor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * XXL-Job 执行器配置（seckill.job.mode=xxl）。
 */
@Configuration
@ConditionalOnProperty(prefix = "seckill.job", name = "mode", havingValue = "xxl")
public class XxlJobConfig {

    @Bean
    public XxlJobSpringExecutor xxlJobExecutor(JobProperties jobProperties) {
        JobProperties.Xxl xxl = jobProperties.getXxl();
        XxlJobSpringExecutor executor = new XxlJobSpringExecutor();
        executor.setAdminAddresses(xxl.getAdminAddresses());
        executor.setAccessToken(xxl.getAccessToken());
        executor.setAppname(xxl.getAppname());
        executor.setAddress(xxl.getAddress());
        executor.setIp(xxl.getIp());
        executor.setPort(xxl.getPort());
        executor.setLogPath(xxl.getLogPath());
        executor.setLogRetentionDays(xxl.getLogRetentionDays());
        return executor;
    }
}
