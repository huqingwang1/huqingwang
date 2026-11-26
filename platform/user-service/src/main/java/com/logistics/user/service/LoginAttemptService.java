package com.logistics.user.service;

import org.springframework.stereotype.Service;

import java.util.concurrent.ConcurrentHashMap;

/**
 * 登录失败计数与锁定（内存级，单实例足够；重启后清零，演示环境可接受）。
 *
 * 设计取舍：请求经网关后来源 IP 均为 127.0.0.1，IP 维度限流无效，
 * 故以「账号名」为维度做失败锁定 —— 这恰好能挡住 admin/adminpass 这类弱口令爆破：
 * 同一账号连续失败 MAX 次即临时锁定 LOCK_MINUTES 分钟。
 *
 * 仅对「存在的账号 + 密码错误」计数，避免被用来 DoS 不存在的账号，也不放大用户枚举。
 */
@Service
public class LoginAttemptService {

    private static final int MAX_ATTEMPTS = 5;
    private static final long LOCK_MS = 15 * 60 * 1000L; // 15 分钟

    private final ConcurrentHashMap<String, Attempt> map = new ConcurrentHashMap<>();

    public boolean isBlocked(String username) {
        Attempt a = map.get(username);
        if (a == null) {
            return false;
        }
        if (a.count >= MAX_ATTEMPTS) {
            if (System.currentTimeMillis() - a.firstFail <= LOCK_MS) {
                return true;
            }
            map.remove(username); // 锁定已过期，自动恢复
            return false;
        }
        return false;
    }

    public void recordFailure(String username) {
        Attempt a = map.computeIfAbsent(username, k -> new Attempt());
        synchronized (a) {
            if (a.count == 0) {
                a.firstFail = System.currentTimeMillis();
            }
            a.count++;
        }
    }

    public void recordSuccess(String username) {
        map.remove(username);
    }

    private static class Attempt {
        int count = 0;
        long firstFail = 0;
    }
}
