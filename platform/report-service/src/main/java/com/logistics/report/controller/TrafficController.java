package com.logistics.report.controller;

import com.logistics.platform.common.AdminOnly;
import com.logistics.platform.common.Result;
import com.logistics.report.service.RealtimeTrafficService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 真实业务流量实时指标接口（仅管理员）。
 * <p>
 * 网关已存在 {@code /api/report/** → lb://report-service}，故本接口经
 * {@code /api/report/traffic/realtime} 即可访问，无需改动网关。
 */
@RestController
@RequestMapping("/report/traffic")
public class TrafficController {

    @Autowired
    private RealtimeTrafficService trafficService;

    /** 实时指标：累计创建运单 / 实时 TPS / 近 15 分钟速率。 */
    @AdminOnly
    @GetMapping("/realtime")
    public Result<Map<String, Object>> realtime() {
        return Result.success(trafficService.snapshot());
    }
}
