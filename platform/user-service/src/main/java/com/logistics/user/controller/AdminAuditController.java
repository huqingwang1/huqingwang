package com.logistics.user.controller;

import com.logistics.platform.common.AdminOnly;
import com.logistics.platform.common.Result;
import com.logistics.user.service.AuditLogger;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端审计日志查询入口。
 *
 * <p>对外路径 {@code GET /api/admin/auth/audit/recent?limit=50}：
 * 该前缀已在网关上路由到本服务（StripPrefix=1 后为 /admin/auth/audit/recent），
 * 且不在白名单内，因此必须是已登录的 ADMIN 才能访问 —— 双重把关：
 * 网关校验令牌有效性，本类上的 {@code @AdminOnly} 再校验角色。
 *
 * <p>为什么挂在 /admin/auth 下而不是新建 /audit 前缀：网关的
 * {@code Path=/api/admin/auth/**} 已覆盖，无需改动路由表，降低回归风险。
 */
@RestController
@RequestMapping("/admin/auth/audit")
public class AdminAuditController {

    @Autowired
    private AuditLogger auditLogger;

    /** 最近审计事件（默认 50 条，最多 500）。 */
    @GetMapping("/recent")
    @AdminOnly
    public Result<java.util.List<java.util.Map<String, Object>>> recent(
            @RequestParam(defaultValue = "50") int limit) {
        return Result.success(auditLogger.recent(limit));
    }

    /** 按动作类型统计，便于看「哪类安全事件最多」。 */
    @GetMapping("/stats")
    @AdminOnly
    public Result<java.util.List<java.util.Map<String, Object>>> stats() {
        return Result.success(auditLogger.stats());
    }
}
