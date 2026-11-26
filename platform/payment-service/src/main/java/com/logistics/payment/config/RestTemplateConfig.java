package com.logistics.payment.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestTemplate;

/**
 * 与 user-service 的 RestTemplateConfig 保持一致的写法。
 * payment-service 退款审核需要直连 logistics-service 查询运单状态。
 */
@Configuration
public class RestTemplateConfig {

    @Bean
    public RestTemplate restTemplate() {
        return new RestTemplate();
    }
}