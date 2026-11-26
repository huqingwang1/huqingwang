package com.logistics.report.controller;

import com.logistics.platform.common.AdminOnly;
import com.logistics.platform.common.Result;
import com.logistics.report.service.RealtimeMonitorCache;
import com.logistics.report.service.RealtimeMonitorSimulator;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 模拟数据管理端接口（仅管理员）— 让管理员控制"异常事件模拟器"的
 * 开关 / 速率 / 批量注入 / 清空历史，用于压力测试系统流畅度。
 *
 * <ul>
 *   <li>GET    /admin/simulator              — 当前状态 + 配置</li>
 *   <li>PUT    /admin/simulator              — 改 enabled / ratePerHour</li>
 *   <li>POST   /admin/simulator/inject       — 立即注入一批</li>
 *   <li>DELETE /admin/simulator/history      — 清空缓存（折线/柱状/流水全归零）</li>
 * </ul>
 */
@RestController
@RequestMapping("/report/admin/simulator")
public class SimulatorController {

    @Autowired
    private RealtimeMonitorSimulator simulator;

    @Autowired
    private com.logistics.report.service.ReportService reportService;

    @AdminOnly
    @GetMapping
    public Result<Map<String, Object>> status() {
        return Result.success(simulator.snapshot());
    }

    /**
     * 模拟数据分析总包：模拟器状态 + 历次测试会话 + 模拟数据多维分析
     * （summary / 等级分布 / 类型分布 / 24h 趋势）。用于"测试完分析模拟数据"。
     */
    @AdminOnly
    @GetMapping("/analysis")
    public Result<Map<String, Object>> analysis() {
        return Result.success(simulator.analysis());
    }

    /**
     * 模拟数据明细列表（仅模拟事件），分页返回 { total, page, size, items }。
     * 支持 type 过滤（类型中文标签，如 "延误"）。用于分析面板分页浏览。
     */
    @AdminOnly
    @GetMapping("/events")
    public Result<Map<String, Object>> events(
            @RequestParam(value = "page", defaultValue = "1") int page,
            @RequestParam(value = "size", defaultValue = "20") int size,
            @RequestParam(value = "type", required = false) String type) {
        return Result.success(reportService.simEventsPage(page, size, type));
    }

    /**
     * 改配置：enabled 与 ratePerHour 均可单独或同时改。
     * body 例：<code>{"enabled":true,"ratePerHour":1800}</code>
     */
    @AdminOnly
    @PutMapping
    public Result<Map<String, Object>> update(@RequestBody Map<String, Object> body) {
        Boolean enabled = null;
        Integer rate = null;
        if (body.containsKey("enabled")) {
            Object v = body.get("enabled");
            if (v instanceof Boolean b) enabled = b;
            else if (v != null) enabled = Boolean.valueOf(v.toString());
        }
        if (body.containsKey("ratePerHour")) {
            Object v = body.get("ratePerHour");
            if (v instanceof Number n) rate = n.intValue();
            else if (v != null) {
                try { rate = Integer.parseInt(v.toString().trim()); } catch (NumberFormatException ignored) {}
            }
        }
        simulator.update(enabled, rate);
        return Result.success(simulator.snapshot());
    }

    /** 立即注入一批事件；type 不传或传错则随机类型。 */
    @AdminOnly
    @PostMapping("/inject")
    public Result<Map<String, Object>> inject(
            @RequestParam(value = "n", defaultValue = "1") int n,
            @RequestParam(value = "type", required = false) String type) {
        List<String> descs = simulator.injectBatch(n, type);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("count", descs.size());
        out.put("lastDesc", descs.isEmpty() ? null : descs.get(descs.size() - 1));
        out.put("firstDesc", descs.isEmpty() ? null : descs.get(0));
        out.put("status", simulator.snapshot());
        return Result.success(out);
    }

    /** 清空监控缓存（折线/柱状/通知流水全部归零）。 */
    @AdminOnly
    @DeleteMapping("/history")
    public Result<Map<String, Object>> clearHistory() {
        simulator.clearHistory();
        return Result.success(simulator.snapshot());
    }
}
