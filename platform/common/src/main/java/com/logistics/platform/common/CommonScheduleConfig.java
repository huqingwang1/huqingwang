package com.logistics.platform.common;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 公共自动配置：开启定时任务（用于幂等存储的过期清理）。
 * 依赖此 common 模块的服务自动生效，无需各自声明。
 */
@Configuration
@EnableScheduling
public class CommonScheduleConfig {
}
