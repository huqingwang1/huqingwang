package com.logistics.report.controller;

import com.logistics.platform.common.AdminOnly;
import com.logistics.platform.common.Result;
import com.logistics.report.service.ReportService;
import com.logistics.report.service.RealtimeMonitorCache;
import com.logistics.report.service.RealtimeMonitorSimulator;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/report")
public class ReportController {

    @Autowired
    private ReportService reportService;

    @Autowired
    private RealtimeMonitorSimulator simulator;

    /** 数据看板（前端 ECharts 数据源，仅管理员） */
    @AdminOnly
    @GetMapping("/dashboard")
    public Result<Map<String, Object>> dashboard() {
        return Result.success(reportService.dashboard());
    }

    /** 人工工单计为客诉（演示，仅管理员） */
    @AdminOnly
    @PostMapping("/complaint")
    public Result<Void> complaint() {
        reportService.addComplaint();
        return Result.success();
    }

    /**
     * 手动注入一次异常事件（演示用）— 配合前端"模拟异常"按钮，
     * 立即看到图表跳动 / 通知流多一条。仅管理员。
     */
    @AdminOnly
    @PostMapping("/admin/exception/simulate")
    public Result<String> simulateException() {
        String desc = simulator.simulateOnce();
        return Result.success(desc);
    }

    // ====================== 实时监控明细查询 ======================

    /**
     * 按小时 key（yyyy-MM-dd-HH）查询该小时所有异常事件明细。
     * 配合前端折线图点击 — "这个小时里有哪些异常"。
     */
    @AdminOnly
    @GetMapping("/admin/exception/by-hour")
    public Result<List<RealtimeMonitorCache.EventVO>> exceptionByHour(
            @RequestParam("hourKey") String hourKey,
            @RequestParam(value = "limit", defaultValue = "100") int limit) {
        return Result.success(reportService.exceptionByHour(hourKey, limit));
    }

    /** 按类型中文标签（延误/破损/...）查询事件明细 — 配合柱状图点击。 */
    @AdminOnly
    @GetMapping("/admin/exception/by-type")
    public Result<List<RealtimeMonitorCache.EventVO>> exceptionByType(
            @RequestParam("label") String label,
            @RequestParam(value = "limit", defaultValue = "100") int limit) {
        return Result.success(reportService.exceptionByType(label, limit));
    }

    /** 按等级（critical/warning/info）查询事件明细 — 配合等级色块点击。 */
    @AdminOnly
    @GetMapping("/admin/exception/by-level")
    public Result<List<RealtimeMonitorCache.EventVO>> exceptionByLevel(
            @RequestParam("level") String level,
            @RequestParam(value = "limit", defaultValue = "100") int limit) {
        return Result.success(reportService.exceptionByLevel(level, limit));
    }

    /** 最近 N 条事件明细 — 配合统计卡/通知流点击。 */
    @AdminOnly
    @GetMapping("/admin/exception/recent")
    public Result<List<RealtimeMonitorCache.EventVO>> exceptionRecent(
            @RequestParam(value = "limit", defaultValue = "100") int limit) {
        return Result.success(reportService.exceptionRecent(limit));
    }

    // ====================== 实时监控明细分页查询（替代 limit 版） ======================

    @AdminOnly
    @GetMapping("/admin/exception/recent-page")
    public Result<Map<String, Object>> exceptionRecentPage(
            @RequestParam(value = "page", defaultValue = "1") int page,
            @RequestParam(value = "size", defaultValue = "10") int size) {
        return Result.success(reportService.exceptionRecentPage(page, size));
    }

    @AdminOnly
    @GetMapping("/admin/exception/by-hour-page")
    public Result<Map<String, Object>> exceptionByHourPage(
            @RequestParam("hourKey") String hourKey,
            @RequestParam(value = "page", defaultValue = "1") int page,
            @RequestParam(value = "size", defaultValue = "10") int size) {
        return Result.success(reportService.exceptionByHourPage(page, size, hourKey));
    }

    @AdminOnly
    @GetMapping("/admin/exception/by-type-page")
    public Result<Map<String, Object>> exceptionByTypePage(
            @RequestParam("label") String label,
            @RequestParam(value = "page", defaultValue = "1") int page,
            @RequestParam(value = "size", defaultValue = "10") int size) {
        return Result.success(reportService.exceptionByTypePage(page, size, label));
    }

    @AdminOnly
    @GetMapping("/admin/exception/by-level-page")
    public Result<Map<String, Object>> exceptionByLevelPage(
            @RequestParam("level") String level,
            @RequestParam(value = "page", defaultValue = "1") int page,
            @RequestParam(value = "size", defaultValue = "10") int size) {
        return Result.success(reportService.exceptionByLevelPage(page, size, level));
    }
}
