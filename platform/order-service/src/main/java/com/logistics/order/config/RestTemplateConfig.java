package com.logistics.order.config;

import org.springframework.cloud.client.loadbalancer.LoadBalanced;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestTemplate;

@Configuration
public class RestTemplateConfig {

    /**
     * 带负载均衡的 RestTemplate：只能用于 **服务名** 调用（lb://service-name）。
     *
     * ⚠️ 不能用它调 http://127.0.0.1:8084 这类「IP+端口」地址。
     *    原因：@LoadBalanced 会让 Spring Cloud LoadBalancer 拦截该RestTemplate 的所有请求，
     *    把 URL 里的主机名（这里是 127.0.0.1）当作**服务名**去 Nacos 查，
     *    查不到就抛 `No instances available for 127.0.0.1`。
     *    实际现象：下单时生成运单失败，订单被降级为 WAYBILL_PENDING（待补单）。
     */
    @Bean
    @LoadBalanced
    public RestTemplate restTemplate() {
        return new RestTemplate();
    }

    /**
     * 直连用的 RestTemplate：**不带** @LoadBalanced，按原始 URL 直连。
     *
     * 用于调用已配置为 IP:端口 的下游（本项目 order.logistics-service-url = http://127.0.0.1:8084）。
     * 同机部署 / 走 NAT 的场景都应该用这个，否则 127.0.0.1 会被误当成 Nacos 服务名。
     */
    @Bean
    public RestTemplate directRestTemplate() {
        return new RestTemplate();
    }
}