package com.logistics.report.config;

import org.springframework.cloud.client.loadbalancer.LoadBalanced;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestTemplate;

/**
 * 跨服务调用：ReportService → NotificationService 拉取最近通知流水。
 *
 * ⚠️ 踩过的坑（与 order-service 同款）：
 *下游地址是 {@code http://127.0.0.1:8085}（服务间直连、不过网关），
 * 但这个 RestTemplate 被标了 @LoadBalanced，导致 Spring Cloud LoadBalancer
 * 把 URL 里的主机名 127.0.0.1 当成 **Nacos 服务名**去查，报：
 *     No servers available for service: 127.0.0.1
 * 导致拉通知流水一直失败（定时任务每 30s 刷一次警告）。
 *
 * 正确做法：IP:端口 直连必须用**不带 @LoadBalanced** 的 RestTemplate。
 */
@Configuration
public class RestTemplateConfig {

    /** 带负载均衡：仅用于服务名（lb://xxx）寻址。 */
    @Bean
    @LoadBalanced
    public RestTemplate restTemplate() {
        return new RestTemplate();
    }

    /** 直连：用于 http://127.0.0.1:8085 这类 IP+端口 形式的调用。 */
    @Bean
    public RestTemplate directRestTemplate() {
        return new RestTemplate();
    }
}