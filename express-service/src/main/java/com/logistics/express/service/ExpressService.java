package com.logistics.express.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.logistics.express.model.Trace;
import com.logistics.express.model.TraceNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

@Service
public class ExpressService {

    private final RedisTemplate<String, Object> redisTemplate;
    private final ObjectMapper objectMapper;
    private final boolean cacheEnabled;

    // 演示数据；生产环境替换为调用 快递100 / 菜鸟 / 顺丰 开放平台 API（并落库 MySQL 快照）
    private final Map<String, Trace> mock = Map.of(
            "SF1234567890", new Trace(
                    "SF1234567890", "顺丰速运", "在途", "预计 2026-08-10 18:00 前送达",
                    List.of(
                            new TraceNode("2026-08-09 09:12", "【深圳】快件已揽收"),
                            new TraceNode("2026-08-09 14:30", "【深圳转运中心】已发出"),
                            new TraceNode("2026-08-09 21:05", "【杭州转运中心】已到达"),
                            new TraceNode("2026-08-10 08:00", "【杭州西湖区】派送中，快递员 王师傅 138****0000")
                    )
            ),
            "YT8888888888", new Trace(
                    "YT8888888888", "圆通速递", "已签收", "已签收",
                    List.of(
                            new TraceNode("2026-08-08 10:00", "【上海】已揽收"),
                            new TraceNode("2026-08-08 22:00", "【杭州转运中心】已到达"),
                            new TraceNode("2026-08-09 11:30", "【杭州】已签收，签收人：门卫")
                    )
            )
    );

    private static final String KEY_PREFIX = "track:";
    private static final String NULL_MARK = "__NULL__";          // 防穿透：空值标记
    private static final int TTL_MIN = 120;                       // 防雪崩：TTL 随机下界
    private static final int TTL_MAX = 300;                       // 防雪崩：TTL 随机上界

    public ExpressService(RedisTemplate<String, Object> redisTemplate,
                          ObjectMapper objectMapper,
                          @Value("${cache.enabled:true}") boolean cacheEnabled) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.cacheEnabled = cacheEnabled;
    }

    /**
     * 查快递轨迹：Redis 一级缓存 → MySQL 持久层快照（此处 mock 代表）→ 第三方实时回源。
     * 对应方案 A 第 15 节：高频查同一单号几乎不落 DB，显著降负载。
     */
    public Trace track(String no) {
        String key = KEY_PREFIX + no;

        // 1) 一级缓存命中 → 直接返回，DB 零访问
        if (cacheEnabled) {
            try {
                Object cached = redisTemplate.opsForValue().get(key);
                if (cached != null) {
                    if (NULL_MARK.equals(cached)) {
                        return new Trace(no, "未知", "查询不到轨迹", "", List.of()); // 防穿透
                    }
                    return objectMapper.convertValue(cached, Trace.class);
                }
            } catch (Exception e) {
                // Redis 不可用 → 降级走 DB，不阻塞主流程
            }
        }

        // 2) 缓存未命中 → 查 DB（此处 mock 代表 MySQL 快照；真实项目再回源第三方并落库）
        Trace dbTrace = mock.getOrDefault(no,
                new Trace(no, "未知", "查询不到轨迹", "", List.of()));
        boolean hit = !"查询不到轨迹".equals(dbTrace.status());

        // 3) 回写缓存：命中写真实轨迹（随机 TTL 防雪崩）；未命中写空标记短 TTL（防穿透）
        //    防击穿：高并发热点单号建议在此加 Redis SETNX 互斥锁 / 逻辑过期重建，只放一个线程回源。
        if (cacheEnabled) {
            try {
                if (hit) {
                    int ttl = ThreadLocalRandom.current().nextInt(TTL_MIN, TTL_MAX + 1);
                    redisTemplate.opsForValue().set(key, dbTrace, ttl, TimeUnit.SECONDS);
                } else {
                    redisTemplate.opsForValue().set(key, NULL_MARK, 60, TimeUnit.SECONDS);
                }
            } catch (Exception ignored) {
                // 写缓存失败不影响本次返回
            }
        }
        return dbTrace;
    }
}
