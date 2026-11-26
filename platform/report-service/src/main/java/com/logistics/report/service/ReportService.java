package com.logistics.report.service;

import com.logistics.platform.common.Result;
import com.logistics.platform.common.event.LogisticsEvent;
import com.logistics.report.entity.DailyMetric;
import com.logistics.report.repository.DailyMetricRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestTemplate;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 报表聚合：累计当日指标 + 计算看板（时效 / 异常率 / 客诉率）。
 * 同时在 dashboard() 中拼接「实时监控」扩展字段（异常趋势/类型分布/等级/最近通知流水）。
 */
@Service
public class ReportService {

    @Autowired
    private DailyMetricRepository metricRepository;

    @Autowired
    private RealtimeMonitorCache monitorCache;

    /**
     * 拉通知流水用**直连**RestTemplate（不带 @LoadBalanced）。
     * ⚠️ 原来注入的是 @LoadBalanced 的 bean，而 notificationUrl 是 http://127.0.0.1:8085，
     *    LB 会把 127.0.0.1 当成 Nacos 服务名 → No instances available → 拉不到流水。
     */
    @Autowired
    @Qualifier("directRestTemplate")
    private RestTemplate restTemplate;

    @Autowired(required = false)
    private RealtimeTrafficService trafficService;

    @Value("${report.window-days:7}")
    private int windowDays;

    @Value("${report.notification-service-url:http://127.0.0.1:8085}")
    private String notificationUrl;

    /** MQ 事件驱动：累加当日指标 + 实时监控缓存 */
    @Transactional
    public void recordEvent(LogisticsEvent event) {
        LocalDate date = event.getOccurredAt() == null ? LocalDate.now() : event.getOccurredAt().toLocalDate();
        DailyMetric m = metricRepository.findByStatDate(date).orElseGet(() -> {
            DailyMetric nm = new DailyMetric();
            nm.setStatDate(date);
            return nm;
        });
        if ("CREATED".equals(event.getStatus())) m.setWaybillCount(m.getWaybillCount() + 1);
        if ("EXCEPTION".equals(event.getStatus())) m.setExceptionCount(m.getExceptionCount() + 1);
        if ("SIGNED".equals(event.getStatus())) m.setSignedCount(m.getSignedCount() + 1);
        metricRepository.save(m);
        monitorCache.pushEvent(event);
        // 真实业务流量实时计数（Redis）；失败不影响主流程落库
        if (trafficService != null) {
            trafficService.record(event);
        }
    }

    /** 人工工单计入客诉 */
    @Transactional
    public void addComplaint() {
        LocalDate today = LocalDate.now();
        DailyMetric m = metricRepository.findByStatDate(today).orElseGet(() -> {
            DailyMetric nm = new DailyMetric();
            nm.setStatDate(today);
            return nm;
        });
        m.setComplaintCount(m.getComplaintCount() + 1);
        metricRepository.save(m);
    }

    /** 看板数据：最近 windowDays 天聚合 + 实时监控扩展字段 */
    public Map<String, Object> dashboard() {
        LocalDate end = LocalDate.now();
        LocalDate start = end.minusDays(windowDays - 1);
        List<DailyMetric> list = metricRepository.findAll().stream()
                .filter(m -> !m.getStatDate().isBefore(start) && !m.getStatDate().isAfter(end))
                .toList();

        long totalWaybill = list.stream().mapToLong(DailyMetric::getWaybillCount).sum();
        long totalException = list.stream().mapToLong(DailyMetric::getExceptionCount).sum();
        long totalSigned = list.stream().mapToLong(DailyMetric::getSignedCount).sum();
        long totalComplaint = list.stream().mapToLong(DailyMetric::getComplaintCount).sum();

        double exceptionRate = totalWaybill == 0 ? 0 : (double) totalException / totalWaybill * 100;
        double complaintRate = totalWaybill == 0 ? 0 : (double) totalComplaint / totalWaybill * 100;

        Map<String, Object> board = new LinkedHashMap<>();
        board.put("windowStart", start);
        board.put("windowEnd", end);
        board.put("totalWaybill", totalWaybill);
        board.put("totalException", totalException);
        board.put("totalSigned", totalSigned);
        board.put("totalComplaint", totalComplaint);
        board.put("exceptionRate", Math.round(exceptionRate * 100.0) / 100.0);
        board.put("complaintRate", Math.round(complaintRate * 100.0) / 100.0);
        board.put("daily", list);

        // === 实时监控扩展字段 ===
        board.put("hourly24h", monitorCache.hourly24h());
        board.put("byType", monitorCache.byType());
        board.put("levelCounts", monitorCache.levelCounts());
        board.put("recentNotifications", monitorCache.recentFeed(5));
        board.put("updatedAt", System.currentTimeMillis());

        // 跨服务拉真实通知流水（与 MQ 累计并行，互不干扰）
        board.put("notificationFeed", fetchRecentNotifications(6));
        return board;
    }

    /** 拉取 notification-service 的最近通知（HTTP，失败降级为 []） */
    private List<?> fetchRecentNotifications(int n) {
        try {
            ResponseEntity<Result<List<Map<String, Object>>>> resp = restTemplate.exchange(
                    notificationUrl + "/notifications/recent?n=" + n,
                    HttpMethod.GET,
                    null,
                    new ParameterizedTypeReference<Result<List<Map<String, Object>>>>() {});
            Result<List<Map<String, Object>>> body = resp.getBody();
            return body == null ? List.of() : body.getData();
        } catch (Exception e) {
            return List.of();
        }
    }

    // ====================== 实时监控明细查询 ======================

    public List<RealtimeMonitorCache.EventVO> exceptionByHour(String hourKey, int limit) {
        return monitorCache.getByHour(hourKey, Math.min(Math.max(limit, 1), 200));
    }

    public List<RealtimeMonitorCache.EventVO> exceptionByType(String label, int limit) {
        return monitorCache.getByType(label, Math.min(Math.max(limit, 1), 200));
    }

    public List<RealtimeMonitorCache.EventVO> exceptionByLevel(String level, int limit) {
        return monitorCache.getByLevel(level, Math.min(Math.max(limit, 1), 200));
    }

    public List<RealtimeMonitorCache.EventVO> exceptionRecent(int limit) {
        return monitorCache.getRecent(Math.min(Math.max(limit, 1), 200));
    }

    /** 最近事件分页（不限维度）。 */
    public Map<String, Object> exceptionRecentPage(int page, int size) {
        return monitorCache.getRecentPage(Math.max(1, page), Math.min(200, Math.max(1, size)));
    }

    /** 按小时分页。 */
    public Map<String, Object> exceptionByHourPage(int page, int size, String hourKey) {
        return monitorCache.getByHourPage(Math.max(1, page), Math.min(200, Math.max(1, size)), hourKey);
    }

    /** 按类型分页。 */
    public Map<String, Object> exceptionByTypePage(int page, int size, String label) {
        return monitorCache.getByTypePage(Math.max(1, page), Math.min(200, Math.max(1, size)), label);
    }

    /** 按等级分页。 */
    public Map<String, Object> exceptionByLevelPage(int page, int size, String level) {
        return monitorCache.getByLevelPage(Math.max(1, page), Math.min(200, Math.max(1, size)), level);
    }

    // ====================== 模拟数据分析 ======================

    /** 模拟数据多维分析（summary / 等级 / 类型 / 24h 趋势） */
    public Map<String, Object> simAnalysis() {
        return monitorCache.simAnalysis();
    }

    /** 模拟数据明细（最近 limit 条，limit 上限 500） */
    public List<RealtimeMonitorCache.EventVO> simEvents(int limit) {
        return monitorCache.simRecent(Math.min(Math.max(limit, 1), 500));
    }

    /** 模拟数据明细分页（page 从 1 起，size 上限 200，可选类型过滤） */
    public Map<String, Object> simEventsPage(int page, int size, String typeLabel) {
        int p = Math.max(1, page);
        int s = Math.min(200, Math.max(1, size));
        return monitorCache.getSimEventsPage(p, s, typeLabel);
    }
}
