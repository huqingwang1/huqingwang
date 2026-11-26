package com.logistics.platform.common;

/**
 * 幂等存储抽象。默认提供内存实现（单实例演示）；
 * 多实例/集群部署时替换为 Redis 实现即可（key = userId:Idempotency-Key）。
 */
public interface IdempotencyStore {

    enum Status {
        /** 处理中（并发重复提交应被拒绝）。 */
        PROCESSING,
        /** 已完成（重复提交直接返回缓存结果）。 */
        COMPLETED
    }

    /** 当前状态；键不存在或已过期返回 null。 */
    Status status(String key);

    /** 标记处理中（带 TTL，毫秒）。 */
    void markProcessing(String key, long ttlMillis);

    /** 标记完成并缓存结果（带 TTL，毫秒）。 */
    void markCompleted(String key, Object result, long ttlMillis);

    /** 清除（业务失败后允许客户端重试）。 */
    void clear(String key);

    /** 取已完成结果；不存在/未完成/过期返回 null。 */
    Object result(String key);
}
