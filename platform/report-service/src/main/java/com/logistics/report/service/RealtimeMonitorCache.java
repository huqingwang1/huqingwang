package com.logistics.report.service;

import com.logistics.platform.common.event.LogisticsEvent;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ConcurrentLinkedDeque;

/**
 * 实时异常监控缓存 — 单 JVM 内存结构。
 * <p>
 * 演示场景专用（H2 重启即清空，本缓存也会丢）。设计上保持轻量、不持久化。
 * <p>
 * 维护：
 * <ul>
 *   <li>近 24 小时分桶 — 用于折线图（每小时异常件数）</li>
 *   <li>异常类型分布 — 用于柱状图</li>
 *   <li>异常等级计数 — critical / warning / info（由异常类型映射）</li>
 *   <li>最近 50 条异常事件流水 — 用于通知流卡片</li>
 *   <li>最近 500 条全量事件 — 用于按小时/类型/等级查询明细</li>
 * </ul>
 */
@Component
public class RealtimeMonitorCache {

    /** 一小时一个槽，最多保留 24 个；按 LocalDateTime.toString("%02d") 作为 key。 */
    private final Map<String, long[]> hourlyBuckets = new LinkedHashMap<>();

    /** 异常类型计数 — key 为类型中文标签 */
    private final Map<String, Long> byType = new LinkedHashMap<>();

    /** 等级计数 */
    private long criticalCount = 0;
    private long warningCount = 0;
    private long infoCount = 0;

    /* ===== 模拟数据专享聚合（与真实异常分离，便于"分析模拟数据"） ===== */
    /** 模拟数据按类型计数（label -> count） */
    private final Map<String, Long> simByType = new LinkedHashMap<>();
    /** 模拟数据等级计数 */
    private long simCritical = 0;
    private long simWarning = 0;
    private long simInfo = 0;
    /** 模拟数据 24h 分桶（与 hourlyBuckets 同构 [critical,warning,info]） */
    private final Map<String, long[]> simHourly = new LinkedHashMap<>();
    /** 模拟数据明细（独立 deque，最多 MAX_SIM_DETAIL 条，供分析面板浏览） */
    private final Deque<EventVO> simEvents = new ConcurrentLinkedDeque<>();

    /** 最近 50 条事件（FIFO，老的丢） */
    private final Deque<FeedItem> recentFeed = new ConcurrentLinkedDeque<>();

    /** 全部事件明细（用于按小时/类型/等级查询），最多保留 MAX_DETAIL 条。 */
    private final Deque<EventVO> allEvents = new ConcurrentLinkedDeque<>();

    private static final DateTimeFormatter HOUR_FMT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd-HH");
    private static final int MAX_FEED = 50;
    private static final int HOURLY_WINDOWS = 24;
    private static final int MAX_DETAIL = 500;
    private static final int MAX_SIM_DETAIL = 2000;

    /** 异常类型映射规则（与 ai-service 的中文文案对齐） */
    private static final Map<String, String> TYPE_LABEL = new LinkedHashMap<>();
    private static final Map<String, String> TYPE_LEVEL = new LinkedHashMap<>();
    static {
        TYPE_LABEL.put("DELAY",      "延误");
        TYPE_LABEL.put("DAMAGE",     "破损");
        TYPE_LABEL.put("LOST",       "丢件");
        TYPE_LABEL.put("REJECT",     "拒收");
        TYPE_LABEL.put("ADDRESS",    "地址异常");
        TYPE_LABEL.put("OTHER",      "其他");
        TYPE_LEVEL.put("DELAY",      "warning");
        TYPE_LEVEL.put("DAMAGE",     "critical");
        TYPE_LEVEL.put("LOST",       "critical");
        TYPE_LEVEL.put("REJECT",     "warning");
        TYPE_LEVEL.put("ADDRESS",    "info");
        TYPE_LEVEL.put("OTHER",      "info");
    }

    public synchronized void pushEvent(LogisticsEvent e) {
        if (!"EXCEPTION".equalsIgnoreCase(e.getStatus())) return;
        String type = (e.getExceptionType() == null || e.getExceptionType().isBlank())
                ? "OTHER" : e.getExceptionType().trim().toUpperCase();
        String label = TYPE_LABEL.getOrDefault(type, "其他");
        String level = TYPE_LEVEL.getOrDefault(type, "info");
        boolean simulated = Boolean.TRUE.equals(e.getSimulated());

        // 1) 分桶
        LocalDateTime ts = e.getOccurredAt() == null ? LocalDateTime.now() : e.getOccurredAt();
        String key = ts.format(HOUR_FMT);
        hourlyBuckets.computeIfAbsent(key, k -> new long[3]); // [critical, warning, info]
        switch (level) {
            case "critical" -> hourlyBuckets.get(key)[0]++;
            case "warning"  -> hourlyBuckets.get(key)[1]++;
            default         -> hourlyBuckets.get(key)[2]++;
        }
        // 滚动裁剪：保留最近 24 个槽
        if (hourlyBuckets.size() > HOURLY_WINDOWS) {
            int overflow = hourlyBuckets.size() - HOURLY_WINDOWS;
            Iterator<String> it = hourlyBuckets.keySet().iterator();
            for (int i = 0; i < overflow && it.hasNext(); i++) it.next();
        }
        // 2) 类型 + 等级
        byType.merge(label, 1L, Long::sum);
        switch (level) {
            case "critical" -> criticalCount++;
            case "warning"  -> warningCount++;
            default         -> infoCount++;
        }
        // 3) 流水
        FeedItem fi = new FeedItem(
                ts, e.getExpressNo(), label, level, e.getDetail(), e.getUserName(), simulated);
        recentFeed.addFirst(fi);
        while (recentFeed.size() > MAX_FEED) recentFeed.pollLast();

        // 4) 全量明细 — 用于按小时/类型/等级查询
        EventVO vo = new EventVO(
                UUID.randomUUID().toString().substring(0, 8),
                ts, e.getOrderNo(), e.getExpressNo(), label, level,
                e.getDetail(), e.getUserName(), simulated);
        allEvents.addFirst(vo);
        while (allEvents.size() > MAX_DETAIL) allEvents.pollLast();

        // 5) 模拟数据专享聚合（独立于全量明细，不随滚动而丢失）
        if (simulated) {
            simByType.merge(label, 1L, Long::sum);
            switch (level) {
                case "critical" -> simCritical++;
                case "warning"  -> simWarning++;
                default         -> simInfo++;
            }
            simHourly.computeIfAbsent(key, k -> new long[3]);
            switch (level) {
                case "critical" -> simHourly.get(key)[0]++;
                case "warning"  -> simHourly.get(key)[1]++;
                default         -> simHourly.get(key)[2]++;
            }
            if (simHourly.size() > HOURLY_WINDOWS) {
                int overflow = simHourly.size() - HOURLY_WINDOWS;
                Iterator<String> sit = simHourly.keySet().iterator();
                for (int i = 0; i < overflow && sit.hasNext(); i++) sit.next();
            }
            simEvents.addFirst(vo);
            while (simEvents.size() > MAX_SIM_DETAIL) simEvents.pollLast();
        }
    }

    /** 近 24h 折线（按时间顺序，旧 → 新） */
    public synchronized List<Map<String, Object>> hourly24h() {
        List<Map<String, Object>> out = new ArrayList<>();
        DateTimeFormatter outFmt = DateTimeFormatter.ofPattern("MM-dd HH:00");
        // 缺失的小时补 0
        LocalDateTime now = LocalDateTime.now().withMinute(0).withSecond(0).withNano(0);
        for (int i = HOURLY_WINDOWS - 1; i >= 0; i--) {
            LocalDateTime slot = now.minusHours(i);
            String key = slot.format(HOUR_FMT);
            long[] arr = hourlyBuckets.getOrDefault(key, new long[3]);
            long total = arr[0] + arr[1] + arr[2];
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("hour", slot.format(outFmt));
            row.put("hourKey", key);            // 给明细查询用
            row.put("total", total);
            row.put("critical", arr[0]);
            row.put("warning",  arr[1]);
            row.put("info",     arr[2]);
            out.add(row);
        }
        return out;
    }

    /** 类型分布 — 给柱状图 */
    public synchronized List<Map<String, Object>> byType() {
        List<Map<String, Object>> out = new ArrayList<>();
        long max = byType.values().stream().mapToLong(Long::longValue).max().orElse(0L);
        byType.forEach((k, v) -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("label", k);
            row.put("count", v);
            row.put("pct", max == 0 ? 0 : Math.round(v * 1000.0 / max) / 10.0);
            out.add(row);
        });
        // 按 count desc
        out.sort((a, b) -> Long.compare((Long) b.get("count"), (Long) a.get("count")));
        return out;
    }

    public synchronized Map<String, Long> levelCounts() {
        Map<String, Long> out = new LinkedHashMap<>();
        out.put("critical", criticalCount);
        out.put("warning",  warningCount);
        out.put("info",     infoCount);
        return out;
    }

    public synchronized List<FeedItem> recentFeed(int n) {
        List<FeedItem> out = new ArrayList<>();
        int i = 0;
        for (FeedItem f : recentFeed) {
            if (i++ >= n) break;
            out.add(f);
        }
        return out;
    }

    // ====================== 明细查询 ======================

    /** 按小时 key（如 "2026-08-11-15"）返回事件列表，按时间倒序。 */
    public synchronized List<EventVO> getByHour(String hourKey, int limit) {
        if (hourKey == null || hourKey.isBlank()) return Collections.emptyList();
        List<EventVO> out = new ArrayList<>();
        for (EventVO vo : allEvents) {
            if (vo.time().format(HOUR_FMT).equals(hourKey)) {
                out.add(vo);
                if (out.size() >= limit) break;
            }
        }
        return out;
    }

    /** 按类型中文标签（如 "延误"、"破损"）返回事件列表。 */
    public synchronized List<EventVO> getByType(String label, int limit) {
        if (label == null || label.isBlank()) return Collections.emptyList();
        List<EventVO> out = new ArrayList<>();
        for (EventVO vo : allEvents) {
            if (label.equals(vo.typeLabel())) {
                out.add(vo);
                if (out.size() >= limit) break;
            }
        }
        return out;
    }

    /** 按等级（critical/warning/info）返回事件列表。 */
    public synchronized List<EventVO> getByLevel(String level, int limit) {
        if (level == null || level.isBlank()) return Collections.emptyList();
        List<EventVO> out = new ArrayList<>();
        for (EventVO vo : allEvents) {
            if (level.equalsIgnoreCase(vo.level())) {
                out.add(vo);
                if (out.size() >= limit) break;
            }
        }
        return out;
    }

    /** 最近 limit 条事件（不限维度）。 */
    public synchronized List<EventVO> getRecent(int limit) {
        List<EventVO> out = new ArrayList<>();
        int i = 0;
        for (EventVO vo : allEvents) {
            if (i++ >= limit) break;
            out.add(vo);
        }
        return out;
    }

    // ====================== 明细分页查询（替代 limit 版，供前端 el-pagination） ======================

    /** 事件全量（head = 最新），用于分页切片。 */
    public synchronized List<EventVO> allEvents() {
        return new ArrayList<>(allEvents);
    }

    /** 按小时 key 过滤后的全量事件（head = 最新）。 */
    public synchronized List<EventVO> filterByHour(String hourKey) {
        if (hourKey == null || hourKey.isBlank()) return Collections.emptyList();
        List<EventVO> out = new ArrayList<>();
        for (EventVO vo : allEvents) {
            if (vo.time().format(HOUR_FMT).equals(hourKey)) out.add(vo);
        }
        return out;
    }

    /** 按类型中文标签过滤后的全量事件（head = 最新）。 */
    public synchronized List<EventVO> filterByType(String label) {
        if (label == null || label.isBlank()) return Collections.emptyList();
        List<EventVO> out = new ArrayList<>();
        for (EventVO vo : allEvents) {
            if (label.equals(vo.typeLabel())) out.add(vo);
        }
        return out;
    }

    /** 按等级过滤后的全量事件（head = 最新）。 */
    public synchronized List<EventVO> filterByLevel(String level) {
        if (level == null || level.isBlank()) return Collections.emptyList();
        List<EventVO> out = new ArrayList<>();
        for (EventVO vo : allEvents) {
            if (level.equalsIgnoreCase(vo.level())) out.add(vo);
        }
        return out;
    }

    /**
     * 通用分页切片：基于已过滤的全量列表，返回 { total, page, size, items }。
     */
    public synchronized Map<String, Object> pageOf(List<EventVO> filtered, int page, int size) {
        int total = filtered.size();
        int from = Math.max(0, (page - 1) * size);
        int to = Math.min(total, from + size);
        List<EventVO> items = from >= total ? Collections.emptyList()
                : new ArrayList<>(filtered.subList(from, to));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("total", total);
        m.put("page", page);
        m.put("size", size);
        m.put("items", items);
        return m;
    }

    public Map<String, Object> getRecentPage(int page, int size) {
        return pageOf(allEvents(), page, size);
    }

    public Map<String, Object> getByHourPage(int page, int size, String hourKey) {
        return pageOf(filterByHour(hourKey), page, size);
    }

    public Map<String, Object> getByTypePage(int page, int size, String label) {
        return pageOf(filterByType(label), page, size);
    }

    public Map<String, Object> getByLevelPage(int page, int size, String level) {
        return pageOf(filterByLevel(level), page, size);
    }

    // ====================== 模拟数据专享分析 ======================

    public synchronized Map<String, Long> simLevelCounts() {
        Map<String, Long> out = new LinkedHashMap<>();
        out.put("critical", simCritical);
        out.put("warning",  simWarning);
        out.put("info",     simInfo);
        return out;
    }

    public synchronized List<Map<String, Object>> simByType() {
        List<Map<String, Object>> out = new ArrayList<>();
        long max = simByType.values().stream().mapToLong(Long::longValue).max().orElse(0L);
        simByType.forEach((k, v) -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("label", k);
            row.put("count", v);
            row.put("pct", max == 0 ? 0 : Math.round(v * 1000.0 / max) / 10.0);
            out.add(row);
        });
        out.sort((a, b) -> Long.compare((Long) b.get("count"), (Long) a.get("count")));
        return out;
    }

    /** 模拟数据 24h 趋势（与 hourly24h 同构，仅含模拟事件） */
    public synchronized List<Map<String, Object>> simHourly24h() {
        List<Map<String, Object>> out = new ArrayList<>();
        DateTimeFormatter outFmt = DateTimeFormatter.ofPattern("MM-dd HH:00");
        LocalDateTime now = LocalDateTime.now().withMinute(0).withSecond(0).withNano(0);
        for (int i = HOURLY_WINDOWS - 1; i >= 0; i--) {
            LocalDateTime slot = now.minusHours(i);
            String key = slot.format(HOUR_FMT);
            long[] arr = simHourly.getOrDefault(key, new long[3]);
            long total = arr[0] + arr[1] + arr[2];
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("hour", slot.format(outFmt));
            row.put("hourKey", key);
            row.put("total", total);
            row.put("critical", arr[0]);
            row.put("warning",  arr[1]);
            row.put("info",     arr[2]);
            out.add(row);
        }
        return out;
    }

    /** 最近 limit 条模拟事件明细 */
    public synchronized List<EventVO> simRecent(int limit) {
        List<EventVO> out = new ArrayList<>();
        int i = 0;
        for (EventVO vo : simEvents) {
            if (i++ >= limit) break;
            out.add(vo);
        }
        return out;
    }

    /**
     * 模拟数据明细分页查询（可选类型过滤），最新在前（head = 最新）。
     * 返回 { total, page, size, items } 供前端 el-pagination 使用。
     */
    public synchronized Map<String, Object> getSimEventsPage(int page, int size, String typeLabel) {
        List<EventVO> all = new ArrayList<>(simEvents); // head = 最新
        List<EventVO> filtered = all;
        if (typeLabel != null && !typeLabel.isBlank()) {
            filtered = new ArrayList<>(all.size());
            for (EventVO vo : all) {
                if (typeLabel.equals(vo.typeLabel())) filtered.add(vo);
            }
        }
        int total = filtered.size();
        int from = Math.max(0, (page - 1) * size);
        int to = Math.min(total, from + size);
        List<EventVO> items = from >= total ? Collections.emptyList()
                : new ArrayList<>(filtered.subList(from, to));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("total", total);
        m.put("page", page);
        m.put("size", size);
        m.put("items", items);
        return m;
    }

    /**
     * 模拟数据完整分析包 — 供「模拟数据分析」面板一次性取用。
     * <ul>
     *   <li>summary: 总事件 / 模拟数 / 真实数 / 模拟占比</li>
     *   <li>simLevel: 模拟等级分布</li>
     *   <li>simByType: 模拟类型分布</li>
     *   <li>simHourly: 模拟 24h 趋势</li>
     * </ul>
     */
    public synchronized Map<String, Object> simAnalysis() {
        long total = criticalCount + warningCount + infoCount;
        long simTotal = simCritical + simWarning + simInfo;
        long realTotal = Math.max(0, total - simTotal);
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("total", total);
        summary.put("simulated", simTotal);
        summary.put("real", realTotal);
        summary.put("simPct", total == 0 ? 0 : Math.round(simTotal * 1000.0 / total) / 10.0);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("summary", summary);
        out.put("simLevel", simLevelCounts());
        out.put("simByType", simByType());
        out.put("simHourly", simHourly24h());
        return out;
    }

    // ====================== 状态查询 / 清空 ======================

    /** 缓存状态 — Simulator 状态页查询用 */
    public synchronized Status status() {
        long total = criticalCount + warningCount + infoCount;
        long simTotal = simCritical + simWarning + simInfo;
        return new Status(
                total,
                criticalCount,
                warningCount,
                infoCount,
                simTotal,
                hourlyBuckets.size(),
                recentFeed.size(),
                allEvents.size()
        );
    }

    /** 清空全部缓存 — 折线/柱状/通知流水全部归零 */
    public synchronized void clear() {
        hourlyBuckets.clear();
        byType.clear();
        criticalCount = 0;
        warningCount = 0;
        infoCount = 0;
        simByType.clear();
        simCritical = 0;
        simWarning = 0;
        simInfo = 0;
        simHourly.clear();
        simEvents.clear();
        recentFeed.clear();
        allEvents.clear();
    }

    // ====================== 内部 record ======================

    public record Status(long totalEvents,
                         long criticalCount,
                         long warningCount,
                         long infoCount,
                         long simulatedCount,
                         int hourlySlotCount,
                         int recentFeedCount,
                         int detailCount) {}

    public record FeedItem(LocalDateTime time, String expressNo, String typeLabel,
                           String level, String detail, String userName, boolean simulated) {}

    /** 完整事件 VO（含 id / orderNo / simulated），用于明细查询响应。 */
    public record EventVO(String id, LocalDateTime time, String orderNo, String expressNo,
                          String typeLabel, String level, String detail, String userName,
                          boolean simulated) {}
}
