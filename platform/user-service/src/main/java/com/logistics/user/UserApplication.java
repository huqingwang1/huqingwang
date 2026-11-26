package com.logistics.user;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.client.discovery.EnableDiscoveryClient;
import org.springframework.context.annotation.ComponentScan;

/**
 * 用户 / 鉴权服务。扫描 com.logistics 以复用 platform-common 中的
 * JwtUtil、Result、GlobalExceptionHandler 等公共组件。
 */
@SpringBootApplication
@EnableDiscoveryClient
@ComponentScan("com.logistics")
public class UserApplication {
    public static void main(String[] args) {
        SpringApplication.run(UserApplication.class, args);
    }
}
