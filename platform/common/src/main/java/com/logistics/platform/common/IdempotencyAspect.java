package com.logistics.platform.common;

import jakarta.servlet.http.HttpServletRequest;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * 幂等切面：拦截被 {@link Idempotent} 标记的方法（通常为写接口）。
 * 从请求头读取 Idempotency-Key，以 userId:Idempotency-Key 为键去重：
 * <ul>
 *   <li>首次请求 → 标记 PROCESSING，执行业务；</li>
 *   <li>业务成功 → 缓存结果（COMPLETED）；</li>
 *   <li>业务失败 → 清除键，允许客户端安全重试；</li>
 *   <li>并发重复提交（仍 PROCESSING）→ 返回 429；</li>
 *   <li>已完成重复提交（COMPLETED）→ 直接返回首次结果。</li>
 * </ul>
 * 等价于「写操作幂等键」设计，无需引入额外中间件。
 */
@Aspect
@Component
public class IdempotencyAspect {

    private final IdempotencyStore store;

    public IdempotencyAspect(IdempotencyStore store) {
        this.store = store;
    }

    @Around("@annotation(idempotent)")
    public Object around(ProceedingJoinPoint pjp, Idempotent idempotent) throws Throwable {
        HttpServletRequest req = currentRequest();
        String key = req.getHeader(HeaderConstants.IDEMPOTENCY);
        if (key == null || key.isBlank()) {
            return pjp.proceed(); // 未带幂等键则不拦截
        }
        String userId = req.getHeader(HeaderConstants.USER_ID);
        String storeKey = (userId == null ? "anon" : userId) + ":" + key;

        IdempotencyStore.Status st = store.status(storeKey);
        if (st == IdempotencyStore.Status.COMPLETED) {
            return store.result(storeKey);
        }
        if (st == IdempotencyStore.Status.PROCESSING) {
            throw new BizException(ErrorCode.RATE_LIMITED);
        }

        store.markProcessing(storeKey, idempotent.ttlMillis());
        try {
            Object result = pjp.proceed();
            store.markCompleted(storeKey, result, idempotent.ttlMillis());
            return result;
        } catch (Throwable t) {
            store.clear(storeKey);
            throw t;
        }
    }

    private HttpServletRequest currentRequest() {
        ServletRequestAttributes attrs = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        if (attrs == null) {
            throw new BizException(ErrorCode.SYSTEM_ERROR, "无法获取请求上下文");
        }
        return attrs.getRequest();
    }
}
