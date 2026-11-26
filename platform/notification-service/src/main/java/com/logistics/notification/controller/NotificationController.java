package com.logistics.notification.controller;

import com.logistics.notification.entity.Notification;
import com.logistics.notification.repository.NotificationRepository;
import com.logistics.notification.service.NoticeService;
import com.logistics.platform.common.AdminOnly;
import com.logistics.platform.common.PageResult;
import com.logistics.platform.common.Result;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/notifications")
public class NotificationController {

    @Autowired
    private NotificationRepository notificationRepository;

    @Autowired
    private NoticeService noticeService;

    /**
     * 内部调用令牌。payment-service 直连 8085 时必须在 X-Internal-Token 头带上它。
     * 作用：网关把 /api/notifications/** 全量转发，没有令牌校验的话
     * 任何登录用户都能伪造一条「退款成功」通知给自己或别人。
     */
    @org.springframework.beans.factory.annotation.Value("${notification.internal-token:logistics-notify-internal-2026}")
    private String internalToken;

    /**
     * 用户端：当前用户的通知列表（按时间倒序）。
     * X-User-Id 由网关 AuthGlobalFilter 注入。
     */
    @GetMapping("/my")
    public Result<List<Notification>> my(
            @RequestHeader("X-User-Id") Long userId,
            @RequestParam(defaultValue = "50") int limit) {
        int n = Math.max(1, Math.min(limit, 200));
        List<Notification> all = notificationRepository.findByUserIdOrderByCreatedAtDesc(userId);
        return Result.success(all.subList(0, Math.min(n, all.size())));
    }

    /**
     * 用户端：未读通知数（顶栏红点用）。
     */
    @GetMapping("/my/unread-count")
    public Result<Map<String, Long>> unreadCount(
            @RequestHeader(value = "X-User-Id", required = false) Long headerUid,
            @RequestParam(value = "userId", required = false) Long paramUid) {
        Long userId = headerUid != null ? headerUid : paramUid;
        Map<String, Long> m = new HashMap<>();
        m.put("unread", userId == null ? 0L
                : notificationRepository.countByUserIdAndReadAtIsNull(userId));
        return Result.success(m);
    }

    /**
     * 用户端：标记已读。
     */
    @PutMapping("/{id}/read")
    public Result<Notification> markRead(
            @RequestHeader("X-User-Id") Long userId,
            @PathVariable Long id) {
        Notification n = notificationRepository.findById(id).orElse(null);
        if (n == null) {
            return Result.fail(404, "通知不存在 (id=" + id + ")");
        }
        if (n.getUserId() != null && !n.getUserId().equals(userId)) {
            return Result.fail(403, "无权操作他人通知");
        }
        if (n.getReadAt() == null) {
            n.setReadAt(LocalDateTime.now());
            notificationRepository.save(n);
        }
        return Result.success(n);
    }

    /**
     * 用户端：全部标记已读。
     */
    @PutMapping("/my/read-all")
    public Result<Map<String, Integer>> readAll(@RequestHeader("X-User-Id") Long userId) {
        List<Notification> all = notificationRepository.findByUserIdOrderByCreatedAtDesc(userId);
        int count = 0;
        LocalDateTime now = LocalDateTime.now();
        for (Notification n : all) {
            if (n.getReadAt() == null) {
                n.setReadAt(now);
                notificationRepository.save(n);
                count++;
            }
        }
        Map<String, Integer> m = new HashMap<>();
        m.put("marked", count);
        return Result.success(m);
    }

    // ================================================================
    // 管理端 / 通用接口
    // ================================================================

    /**
     * 内部接口：写入支付 / 退款通知（供 payment-service 直接内网调用）。
     *
     * <p>路径以 {@code /_} 开头，与 order-service 的 {@code /_status}/{@code /_owner} 同一约定：
     * 仅供内网服务间调用，用户端/管理端不暴露。payment-service 不经过网关，
     * 直连 8085 写入，避免通知链路依赖网关可用性。</p>
     *
     * <p>事件键：PAY_SUCCESS / REFUND_APPLIED / REFUND_APPROVED /
     * REFUND_REJECTED / REFUND_COMPLETED。</p>
     *
     * <p>幂等由dedupKey = bizType:orderNo:event 保证，重复调用返回 {@code duplicated=true}。</p>
     */
    @PostMapping("/_push")
    public Result<Map<String, Object>> push(@RequestHeader(value = "X-Internal-Token", required = false) String token,
                                           @RequestParam String eventKey,
                                           @RequestParam Long userId,
                                           @RequestParam String orderNo,
                                           @RequestParam(required = false) String expressNo,
                                           @RequestParam(required = false) String amount,
                                           @RequestParam(required = false) String tradeNo,
                                           @RequestParam(required = false) String handler,
                                           @RequestParam(required = false) String remark) {
        // ⚠️ 网关把 /api/notifications/** 全部转发过来，若不校验，任何登录用户都能伪造
        //    「退款成功」通知。内部服务直连 8085 时带内部令牌，网关过来的直接拒绝。
        if (!internalToken.equals(token)) {
            return Result.fail(403, "该接口仅供内网服务调用");
        }
        boolean created = noticeService.pushPaymentNotice(
                eventKey, userId, orderNo, expressNo, amount, tradeNo, handler, remark);
        Map<String, Object> m = new HashMap<>();
        m.put("created", created);
        m.put("duplicated", !created);
        return Result.success(m);
    }

    /** 全部通知（管理端，按创建时间倒序分页） */
    @AdminOnly
    @GetMapping
    public Result<PageResult<Notification>> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        int p = Math.max(1, page);
        int s = Math.min(100, Math.max(1, size));
        org.springframework.data.domain.Page<Notification> pg = notificationRepository.findAll(
                PageRequest.of(p - 1, s, Sort.by(Sort.Direction.DESC, "createdAt")));
        return Result.success(PageResult.fromPage(pg.getTotalElements(), pg.getContent(), p, s));
    }

    /**
     * 最近 n 条通知（按创建时间倒序）。
     * 用于管理端「实时异常监控」卡片的通知流水。
     */
    @AdminOnly
    @GetMapping("/recent")
    public Result<List<Notification>> recent(@RequestParam(defaultValue = "5") int n) {
        int limit = Math.max(1, Math.min(n, 50));
        return Result.success(notificationRepository.findAll().stream()
                .sorted((a, b) -> b.getCreatedAt().compareTo(a.getCreatedAt()))
                .limit(limit)
                .toList());
    }

    @AdminOnly
    @GetMapping("/{expressNo}")
    public Result<List<Notification>> byExpress(@PathVariable String expressNo) {
        return Result.success(notificationRepository.findByExpressNo(expressNo));
    }

    @AdminOnly
    @GetMapping("/by-id/{id}")
    public Result<Notification> byId(@PathVariable Long id) {
        return notificationRepository.findById(id)
                .map(Result::success)
                .orElseGet(() -> Result.fail(404, "通知不存在 (id=" + id + ")"));
    }

    @AdminOnly
    @PostMapping("/{id}/resend")
    public Result<Notification> resend(@PathVariable Long id) {
        return notificationRepository.findById(id).map(orig -> {
            Notification n = new Notification();
            n.setExpressNo(orig.getExpressNo());
            n.setReceiverName(orig.getReceiverName());
            n.setUserId(orig.getUserId());
            n.setChannel(orig.getChannel());
            n.setContent(orig.getContent());
            n.setLogisticsStatus(orig.getLogisticsStatus());
            n.setTitle(orig.getTitle());
            n.setLocation(orig.getLocation());
            n.setStatus("SENT");
            n.setCreatedAt(LocalDateTime.now());
            return Result.success(notificationRepository.save(n));
        }).orElseGet(() -> Result.fail(404, "通知不存在 (id=" + id + ")"));
    }
}
