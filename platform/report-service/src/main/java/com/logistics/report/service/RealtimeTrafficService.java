package com.logistics.report.service;

import com.logistics.platform.common.event.LogisticsEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * 真实业务流量实时计数 — 基于 Redis。
 * <p>
 * 数据源：report-service 已经在消费 RocketMQ 的 {@code LOGISTICS_EVENT}
 * （每生成一张运单 / 每签收一个包裹都会到达这里）。本服务把这些"真实到达的事件"
 * 累加成可观测的实时指标，替代旧版纯随机模拟器，用于大屏真实展示高并发流量：
 * <ul>
 *   <li>累计创建运单数（INCR，持久化于 Redis，重启不丢）</li>
 *   <li>滑动 60 秒窗口 → 实时 TPS（近似每秒事件数 / QPS）</li>
 *   <li>按分钟分桶 → 近 15 分钟速率曲线</li>
 * </ul>
 * Redis 不可用时整块降级（不抛异常、不影响主业务流程落库）。
 */
@Service
public class RealtimeTrafficService {

    private static final Logger log = LoggerFactory.getLogger(RealtimeTrafficService.class);

    private static final String KEY_TOTAL = "logi:traffic:total:created";
    private static final String MIN_PREFIX = "logi:traffic:min:";
    private static final String WIN_KEY = "logi:traffic:win";
    private static final DateTimeFormatter MIN_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmm");
    private static final int WIN_SECONDS = 60;
    private static final int WIN_KEEP = 120;     // ZSET 仅保留最近 120s
    private static final int MIN_KEEP = 15;      // 曲线保留最近 15 分钟

    @Autowired(required = false)
    private StringRedisTemplate redis;

    /** 真实事件到达：仅统计 CREATED / SIGNED 这类核心业务信号。 */
    public void record(LogisticsEvent e) {
        if (redis == null) return;
        try {
            String status = e == null ? null : e.getStatus();
            if (!"CREATED".equalsIgnoreCase(status) && !"SIGNED".equalsIgnoreCase(status)) {
                return;
            }
            long nowSec = System.currentTimeMillis() / 1000;
            String minKey = MIN_PREFIX + LocalDateTime.now().format(MIN_FMT);
            redis.opsForValue().increment(KEY_TOTAL);
            redis.opsForValue().increment(minKey);
            redis.expire(minKey, Duration.ofSeconds(TimeUnit.MINUTES.toSeconds(MIN_KEEP)));
            // 滑动窗口：ZSET(score = 秒时间戳)，用于近似实时 TPS
            redis.opsForZSet().add(WIN_KEY, UUID.randomUUID().toString(), nowSec);
            redis.expire(WIN_KEY, Duration.ofSeconds(WIN_KEEP));
            // 清理 120s 之前的窗口数据，防止无限增长
            redis.opsForZSet().removeRangeByScore(WIN_KEY, 0, nowSec - WIN_KEEP);
        } catch (Exception ex) {
            // 降级：Redis 故障绝不影响业务事件落库
            log.warn("[RealtimeTraffic] record failed: {}", ex.getMessage());
        }
    }

    /** 实时指标快照（供大屏展示）。 */
    public Map<String, Object> snapshot() {
        Map<String, Object> m = new LinkedHashMap<>();
        if (redis == null) {
            m.put("available", false);
            m.put("reason", "Redis 未连接");
            return m;
        }
        try {
            long total = parseLong(redis.opsForValue().get(KEY_TOTAL));
            long nowSec = System.currentTimeMillis() / 1000;
            // 滑动 60s 窗口计数 → 近似 TPS（每秒事件数）
            Long winCount = redis.opsForZSet().count(WIN_KEY, nowSec - WIN_SECONDS, nowSec);
            long tps = winCount == null ? 0 : winCount;
            // 近 15 分钟每分钟速率
            List<Map<String, Object>> series = new ArrayList<>();
            LocalDateTime now = LocalDateTime.now().withSecond(0).withNano(0);
            long peak = 0;
            for (int i = MIN_KEEP - 1; i >= 0; i--) {
                LocalDateTime slot = now.minusMinutes(i);
                String k = MIN_PREFIX + slot.format(MIN_FMT);
                long c = parseLong(redis.opsForValue().get(k));
                peak = Math.max(peak, c);
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("minute", slot.format(DateTimeFormatter.ofPattern("HH:mm")));
                row.put("count", c);
                series.add(row);
            }
            m.put("available", true);
            m.put("totalCreated", total);
            m.put("tps", tps);
            m.put("lastMinuteRate", series.get(series.size() - 1).get("count"));
            m.put("peakMinuteRate", peak);
            m.put("series", series);
            m.put("updatedAt", System.currentTimeMillis());
        } catch (Exception ex) {
            m.put("available", false);
            m.put("reason", ex.getMessage());
        }
        return m;
    }

    private long parseLong(String s) {
        if (s == null || s.isBlank()) return 0L;
        try {
            return Long.parseLong(s);
        } catch (Exception e) {
            return 0L;
        }
    }
}
