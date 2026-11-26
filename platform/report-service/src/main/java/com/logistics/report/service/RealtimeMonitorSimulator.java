package com.logistics.report.service;

import com.logistics.platform.common.event.LogisticsEvent;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 异常事件模拟器 — 演示场景专用。
 * <p>
 * 可运行时控制：开关、速率（条/小时）、立即批量注入、清空历史。
 * <p>
 * 调度实现：自管 {@link ScheduledExecutorService}（每秒一次 tick），按
 * <code>ratePerHour / 3600.0</code> 累积率计算本秒应推条数 → 用户可设置
 * 0–数十万 级任意速率，模拟高并发/低负载场景，测试系统流畅度。
 * <p>
 * 关闭后心跳停止，已有缓存数据保留供看板观察。
 *
 * @author logistics
 */
@Component
public class RealtimeMonitorSimulator {

    private static final Logger log = LoggerFactory.getLogger(RealtimeMonitorSimulator.class);

    /** 6 种异常类型 + 等级映射（与 RealtimeMonitorCache 对齐） */
    private static final List<String[]> TYPES = List.of(
            new String[]{ "DELAY",   "客户来电反馈中转滞留 4 小时" },
            new String[]{ "DAMAGE",  "外包装破损，内件疑似挤压" },
            new String[]{ "LOST",    "末端网点反馈包裹丢失" },
            new String[]{ "REJECT",  "收件人拒签" },
            new String[]{ "ADDRESS", "收件地址有误，无法联系" },
            new String[]{ "OTHER",   "签收异常需人工核查" }
    );

    /** 用户可见类型中文标签（给 UI 显示用） */
    public static final List<String[]> TYPE_LABELS = List.of(
            new String[]{ "DELAY",   "延误" },
            new String[]{ "DAMAGE",  "破损" },
            new String[]{ "LOST",    "丢失" },
            new String[]{ "REJECT",  "拒签" },
            new String[]{ "ADDRESS", "地址异常" },
            new String[]{ "OTHER",   "其他" }
    );

    private static final String[] EXPRESS_PREFIX = { "SF", "YT", "JD", "ZT", "DBL" };
    private static final String[] NAMES = { "张三", "李四", "王五", "赵六", "钱七", "孙八", "周九", "吴十" };

    /** 单次批量推送上限 — 防止速率被异常调高时一秒钟内打死下游 */
    private static final int BATCH_CAP_PER_TICK = 200;

    private final RealtimeMonitorCache cache;
    private final Random random = new Random();

    /* —— 运行期状态 —— */
    private final AtomicBoolean enabled = new AtomicBoolean(false);
    private final AtomicInteger ratePerHour = new AtomicInteger(450);
    private final AtomicLong totalInjected = new AtomicLong(0);
    private final AtomicLong sessionInjected = new AtomicLong(0);
    private final AtomicReference<Instant> lastStartedAt = new AtomicReference<>();
    private final AtomicReference<Instant> lastStoppedAt = new AtomicReference<>();
    private final AtomicReference<Instant> lastInjectedAt = new AtomicReference<>();
    /** 上一次注入事件的简述（用于 UI Toast） */
    private final AtomicReference<String> lastInjectedDesc = new AtomicReference<>();

    /** 自管调度器 — 用于支持运行时切换开关与频率 */
    private ScheduledExecutorService executor;
    private ScheduledFuture<?> tickTask;

    /** 累积器 — 浮点残留保证长时间下累计速率不漂移 */
    private double reserve = 0.0;

    /** 测试会话记录（每次 启动→停止 或 手动注入批次 都记为一次"测试"） */
    private final List<Map<String, Object>> sessions = new ArrayList<>();
    private Map<String, Object> curSession = null;
    private static final int MAX_SESSIONS = 50;

    public RealtimeMonitorSimulator(RealtimeMonitorCache cache) {
        this.cache = cache;
    }

    @PostConstruct
    public void init() {
        log.info("[RealtimeMonitorSimulator] 初始化完成：默认 enabled=false, ratePerHour=450。");
        // 默认关闭：用户每次进入「模拟数据」页面需要手动开启，避免刷新后自动跑数据。
        seedHistory();
    }

    @PreDestroy
    public void shutdown() {
        stop();
        if (executor != null) {
            executor.shutdownNow();
            try {
                executor.awaitTermination(2, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /**
     * 启动时回放近 6 小时历史数据 — 让折线/柱状图首次加载就有内容。
     * 标记为模拟数据，使其计入"模拟数据分析"。
     */
    private void seedHistory() {
        log.info("[RealtimeMonitorSimulator] 注入近 6 小时历史异常演示数据");
        for (int i = 0; i < 22; i++) {
            String[] t = TYPES.get(random.nextInt(TYPES.size()));
            LogisticsEvent e = new LogisticsEvent();
            e.setStatus("EXCEPTION");
            e.setExceptionType(t[0]);
            e.setDetail(t[1]);
            e.setExpressNo(randomExpressNo());
            e.setUserName(NAMES[random.nextInt(NAMES.length)]);
            e.setSimulated(true);
            int backMinutes = random.nextInt(6 * 60);
            e.setOccurredAt(LocalDateTime.now().minusMinutes(backMinutes));
            cache.pushEvent(e);
        }
    }

    /* ========== 启动 / 停止 / 调参 ========== */

    public synchronized void start() {
        if (executor == null || executor.isShutdown()) {
            executor = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "realtime-simulator");
                t.setDaemon(true);
                return t;
            });
        }
        if (tickTask != null && !tickTask.isCancelled()) {
            return; // 已在运行
        }
        reserve = 0.0;
        sessionInjected.set(0);
        lastStartedAt.set(Instant.now());
        beginSession();
        tickTask = executor.scheduleAtFixedRate(this::safeTick, 0, 1, TimeUnit.SECONDS);
        enabled.set(true);
        log.info("[RealtimeMonitorSimulator] 心跳已启动 ratePerHour={}", ratePerHour.get());
    }

    public synchronized void stop() {
        if (tickTask != null) {
            tickTask.cancel(false);
            tickTask = null;
        }
        lastStoppedAt.set(Instant.now());
        enabled.set(false);
        reserve = 0.0;
        closeSession();
        log.info("[RealtimeMonitorSimulator] 心跳已停止，本会话累计 {} 条", sessionInjected.get());
    }

    /** 开启一次新的测试会话（记开始时间 / 当时的速率 / 注入计数） */
    private synchronized void beginSession() {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("id", "S" + System.nanoTime());
        s.put("startedAt", Instant.now().toString());
        s.put("endedAt", null);
        s.put("ratePerHour", ratePerHour.get());
        s.put("injected", 0);
        s.put("running", true);
        if (sessions.size() >= MAX_SESSIONS) sessions.remove(0);
        sessions.add(s);
        curSession = s;
    }

    /** 结束当前会话（记结束时间） */
    private synchronized void closeSession() {
        if (curSession != null) {
            curSession.put("endedAt", Instant.now().toString());
            curSession.put("running", false);
            curSession = null;
        }
    }

    /**
     * 一站式更新 — 启用状态和速率可同时改。
     * @return 改完之后的最新状态
     */
    public synchronized void update(Boolean newEnabled, Integer newRate) {
        if (newRate != null) {
            int clamped = Math.max(0, newRate);
            ratePerHour.set(clamped);
        }
        boolean wantEnabled = newEnabled != null ? newEnabled : enabled.get();
        if (wantEnabled) {
            start();
        } else {
            stop();
        }
    }

    /* ========== 立即注入 / 清空 ========== */

    /** 立即注入一批事件。可指定类型（不指定则随机）。 */
    public synchronized List<String> injectBatch(int n, String typeCode) {
        int clamped = Math.max(0, Math.min(n, 1000));
        List<String> descs = new ArrayList<>(clamped);

        // 手动注入前如果没有运行中的会话，先开启一个临时会话；
        // 注入完成后若模拟器整体未启用，则自动关闭该临时会话，
        // 否则页面会永远显示“进行中”。
        boolean hadRunningSession = curSession != null && Boolean.TRUE.equals(curSession.get("running"));
        if (!hadRunningSession) {
            beginSession();
        }

        for (int i = 0; i < clamped; i++) {
            String[] t = pickType(typeCode);
            descs.add(buildAndPush(t[0], t[1]));
        }

        if (!hadRunningSession && !enabled.get()) {
            closeSession();
        }
        return descs;
    }

    /** 单条注入（保留旧行为，前端 dashboard 的「模拟异常」按钮调它） */
    public synchronized String simulateOnce() {
        String[] t = TYPES.get(random.nextInt(TYPES.size()));
        return buildAndPush(t[0], t[1]);
    }

    /** 清空监控缓存（折线/柱状/通知流水全部归零） */
    public void clearHistory() {
        cache.clear();
    }

    /* ========== 状态查询 ========== */

    public RealtimeMonitorCache.Status getCacheStatus() {
        return cache.status();
    }

    public java.util.Map<String, Object> snapshot() {
        java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
        Instant started = lastStartedAt.get();
        Instant stopped = lastStoppedAt.get();
        Instant lastInject = lastInjectedAt.get();
        long uptimeSec = (started != null && enabled.get())
                ? Math.max(0, Instant.now().getEpochSecond() - started.getEpochSecond())
                : 0;
        m.put("enabled", enabled.get());
        m.put("ratePerHour", ratePerHour.get());
        m.put("totalInjected", totalInjected.get());
        m.put("sessionInjected", sessionInjected.get());
        m.put("lastStartedAt", started == null ? null : started.toString());
        m.put("lastStoppedAt", stopped == null ? null : stopped.toString());
        m.put("lastInjectedAt", lastInject == null ? null : lastInject.toString());
        m.put("lastInjectedDesc", lastInjectedDesc.get());
        m.put("uptimeSeconds", uptimeSec);
        m.put("cache", cache.status());
        return m;
    }

    /** 测试会话列表（最近优先）。 */
    public synchronized List<Map<String, Object>> sessions() {
        List<Map<String, Object>> out = new ArrayList<>(sessions);
        Collections.reverse(out);
        return out;
    }

    /**
     * 模拟数据分析总包 — 合并：
     * <ul>
     *   <li>simulator: 模拟器当前状态/配置</li>
     *   <li>sessions: 历次测试会话（开始/结束/速率/注入数）</li>
     *   <li>data: 模拟数据多维分析（summary/等级/类型/24h 趋势）</li>
     * </ul>
     */
    public synchronized java.util.Map<String, Object> analysis() {
        java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("simulator", snapshot());
        m.put("sessions", sessions());
        m.put("data", cache.simAnalysis());
        return m;
    }

    /* ========== 内部 ========== */

    private void safeTick() {
        try {
            tick();
        } catch (Throwable t) {
            log.warn("[RealtimeMonitorSimulator] tick failed: {}", t.getMessage());
        }
    }

    private void tick() {
        if (!enabled.get()) return;
        int rate = ratePerHour.get();
        if (rate <= 0) return;
        reserve += rate / 3600.0;
        int n = (int) Math.floor(reserve);
        if (n > 0) reserve -= n;
        if (n > BATCH_CAP_PER_TICK) n = BATCH_CAP_PER_TICK;
        for (int i = 0; i < n; i++) {
            String[] t = TYPES.get(random.nextInt(TYPES.size()));
            buildAndPush(t[0], t[1]);
        }
    }

    private String[] pickType(String code) {
        if (code == null || code.isEmpty()) {
            return TYPES.get(random.nextInt(TYPES.size()));
        }
        for (String[] t : TYPES) {
            if (t[0].equalsIgnoreCase(code)) return t;
        }
        return TYPES.get(random.nextInt(TYPES.size()));
    }

    private String buildAndPush(String typeCode, String detail) {
        LogisticsEvent e = new LogisticsEvent();
        e.setStatus("EXCEPTION");
        e.setExceptionType(typeCode);
        e.setDetail(detail);
        e.setExpressNo(randomExpressNo());
        e.setUserName(NAMES[random.nextInt(NAMES.length)]);
        e.setOccurredAt(LocalDateTime.now());
        e.setSimulated(true); // 标记模拟数据，供"模拟数据分析"区分
        cache.pushEvent(e);
        String desc = typeCode + " / " + detail + " / " + e.getExpressNo();

        // 累加当前测试会话的注入计数（手动注入也会开启/接续会话）
        synchronized (this) {
            if (curSession == null || !Boolean.TRUE.equals(curSession.get("running"))) {
                beginSession();
            }
            int cnt = ((Number) curSession.get("injected")).intValue() + 1;
            curSession.put("injected", cnt);
        }

        totalInjected.incrementAndGet();
        sessionInjected.incrementAndGet();
        lastInjectedAt.set(Instant.now());
        lastInjectedDesc.set(desc);
        return desc;
    }

    private String randomExpressNo() {
        return EXPRESS_PREFIX[random.nextInt(EXPRESS_PREFIX.length)]
                + String.format("%010d", random.nextInt(10_000_000_0));
    }
}
