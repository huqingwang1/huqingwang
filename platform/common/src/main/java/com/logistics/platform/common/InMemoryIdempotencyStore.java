package com.logistics.platform.common;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 基于 ConcurrentHashMap 的内存幂等存储（单实例演示用）。
 * 带 TTL：过期自动惰性清除，并定时全量清理。
 * 集群部署请实现 Redis 版（key 结构保持一致：userId:Idempotency-Key）。
 */
@Component
public class InMemoryIdempotencyStore implements IdempotencyStore {

    private final Map<String, Node> map = new ConcurrentHashMap<>();

    private static final class Node {
        final Status status;
        final Object result;
        final long expireAt;

        Node(Status status, Object result, long expireAt) {
            this.status = status;
            this.result = result;
            this.expireAt = expireAt;
        }
    }

    private boolean expired(Node n) {
        return n == null || n.expireAt < System.currentTimeMillis();
    }

    @Override
    public Status status(String key) {
        Node n = map.get(key);
        if (expired(n)) {
            if (n != null) map.remove(key);
            return null;
        }
        return n.status;
    }

    @Override
    public void markProcessing(String key, long ttlMillis) {
        map.put(key, new Node(Status.PROCESSING, null, System.currentTimeMillis() + ttlMillis));
    }

    @Override
    public void markCompleted(String key, Object result, long ttlMillis) {
        map.put(key, new Node(Status.COMPLETED, result, System.currentTimeMillis() + ttlMillis));
    }

    @Override
    public void clear(String key) {
        map.remove(key);
    }

    @Override
    public Object result(String key) {
        Node n = map.get(key);
        if (expired(n)) {
            if (n != null) map.remove(key);
            return null;
        }
        return n.status == Status.COMPLETED ? n.result : null;
    }

    /** 定时清理过期条目，避免内存泄漏。 */
    @Scheduled(fixedDelay = 60_000)
    public void evict() {
        long now = System.currentTimeMillis();
        map.entrySet().removeIf(e -> e.getValue().expireAt < now);
    }
}
