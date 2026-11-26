package com.logistics.order.controller;

import com.logistics.order.entity.Order;
import com.logistics.order.service.OrderService;
import com.logistics.platform.common.AdminOnly;
import com.logistics.platform.common.Idempotent;
import com.logistics.platform.common.PageResult;
import com.logistics.platform.common.Result;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/orders")
public class OrderController {

    @Autowired
    private OrderService orderService;

    @Autowired
    private com.logistics.order.repository.OrderRepository orderRepository;

    /**
     * 运费预估。必须声明在 /{id} 之前，避免 "estimate" 被当成订单 id 解析为 Long 而报 500。
     */
    @GetMapping("/estimate")
    public Result<java.math.BigDecimal> estimate(
            @RequestParam(required = false) java.math.BigDecimal weight) {
        return Result.success(orderService.estimateFee(weight));
    }

    @Idempotent
    @PostMapping
    public Result<OrderService.WaybillResp> create(
            @RequestHeader("X-User-Id") Long userId,
            @Valid @RequestBody OrderService.CreateReq req) {
        OrderService.CreateResult cr = orderService.create(userId, req);
        OrderService.WaybillResp resp = new OrderService.WaybillResp();
        resp.id = cr.order.getId();
        resp.orderNo = cr.order.getOrderNo();
        resp.expressNo = cr.order.getExpressNo();
        resp.company = "SF";
        resp.replayed = cr.replayed;
        return Result.success(resp);
    }

    /**
     * 内部聚合：当前用户订单总数（供 user-service 调用）。
     * 用户端调用计数意义不大；user-service 用 `X-User-Id` 头转发鉴权。
     */
    @GetMapping("/_count")
    public Result<Long> count(@RequestHeader("X-User-Id") Long userId,
                              @RequestParam(required = false) Long userIdOverride) {
        Long uid = userIdOverride != null ? userIdOverride : userId;
        return Result.success(orderService.countByUser(uid));
    }

    /**
     * 内部接口：按订单号查订单状态（供 payment-service 漏账检测交叉校验用）。
     *
     * <p>为什么不用 {@code GET /orders/admin}：那个接口标了 {@code @AdminOnly}，
     * 鉴权靠网关注入的 X-User-Roles 头并自验签，内部服务伪造不了，
     * 结果支付服务只能拿到 403 → 漏账检测形同虚设。
     * 路径以 {@code /_} 开头，与 {@code /_count} 同一约定：仅供内网服务间调用。</p>
     *
     * <p>返回订单状态（CREATED/PAID/WAYBILL_CREATED/CANCELLED），查不到返回 UNKNOWN。</p>
     */
    @GetMapping("/_status")
    public Result<String> internalStatus(@RequestParam String orderNo) {
        return Result.success(orderRepository
                .findByOrderNo(orderNo)
                .map(Order::getStatus)
                .orElse("UNKNOWN"));
    }

    /**
     * 内部接口：按订单号查【订单归属用户 id】（供 payment-service 发站内通知用）。
     *
     * <p>为什么需要：支付/退款通知要写进notification-service 的 t_notification，
     * 而那张表按 {@code userId} 过滤用户端列表；payment-service 自己不存userId，
     * 必须反查订单归属，否则通知写不进去（或写到 0 号用户头上）。</p>
     * <p>约定同 {@code /_status}：路径以 {@code /_} 开头，仅供内网服务间调用。</p>
     *
     * @return 归属用户 id；订单不存在返回 0（调用方据此跳过发通知）
     */
    @GetMapping("/_owner")
    public Result<Long> internalOwner(@RequestParam String orderNo) {
        return Result.success(orderRepository
                .findByOrderNo(orderNo)
                .map(Order::getUserId)
                .orElse(0L));
    }

    /**
     * 内部接口：按订单号查运单号（供 payment-service 退款后同步取消运单用）。
     *
     * <p>为什么需要：运单取消接口 {@code PUT /waybills/{expressNo}/cancel} 以运单号为路径，
     * 而退款流程手上只有订单号，必须先换算出运单号才能取消。</p>
     * <p>约定同 {@code /_status}：路径以 {@code /_} 开头，仅供内网服务间调用。</p>
     */
    @GetMapping("/_expressNo")
    public Result<String> internalExpressNo(@RequestParam String orderNo) {
        return Result.success(orderRepository
                .findByOrderNo(orderNo)
                .map(Order::getExpressNo)
                .orElse(null));
    }

    /**
     * 内部接口：按订单号取消订单（供 payment-service 退款成功后同步取消用）。
     *
     * <p>事故背景：退款只改了 payment 一侧的 status，t_order 仍停在 WAYBILL_CREATED，
     * 导致 AI 客服把「已退款」的订单播报成「运输中」。
     * 退款即终止，因此订单必须同步置为 CANCELLED。</p>
     * <p>约定同 {@code /_status}：路径以 {@code /_} 开头，仅供内网服务间调用。</p>
     */
    @PostMapping("/_cancelByNo")
    public Result<String> internalCancelByNo(@RequestParam String orderNo,
                                             @RequestParam(required = false) String reason) {
        return orderRepository.findByOrderNo(orderNo)
                .map(o -> {
                    // 幂等：已是终态直接返回，不再重复写
                    if (!"CANCELLED".equals(o.getStatus())) {
                        o.setStatus("CANCELLED");
                        orderRepository.save(o);
                    }
                    return Result.success("CANCELLED");
                })
                .orElseGet(() -> Result.fail(404, "订单不存在：" + orderNo));
    }

    @GetMapping
    public Result<List<?>> list(@RequestHeader("X-User-Id") Long userId) {
        return Result.success(orderService.listByUser(userId));
    }

    /**
     * 用户端订单详情：仅 owner 可读；ADMIN 可读所有（便于管理端兼容）。
     * 网关会在请求头带上 X-User-Id + X-User-Roles；ADMIN 在 common AuthzAspect 里判过，
     * 这里直接读 header 的角色字符串判定。
     */
    @GetMapping("/{id}")
    public Result<?> detail(@RequestHeader("X-User-Id") Long userId,
                            @RequestHeader(value = "X-User-Roles", required = false) String roles,
                            @PathVariable Long id) {
        boolean isAdmin = roles != null && roles.contains("ADMIN");
        return Result.success(orderService.detailForUser(userId, isAdmin, id));
    }

    /**
     * 用户端编辑：白名单 receiverName / receiverPhone / receiverAddr / note。
     * 网关按 /api/orders/** 路由后剥离 /api 前缀，匹配此处。
     * 管理端编辑走 PUT /orders/admin/{id}（@AdminOnly），互不影响。
     */
    @PutMapping("/{id}")
    public Result<Order> userUpdate(@RequestHeader("X-User-Id") Long userId,
                                    @PathVariable Long id,
                                    @RequestBody OrderService.UserUpdateReq req) {
        return Result.success(orderService.userUpdate(userId, id, req));
    }

    /**
     * 用户端取消订单。仅 owner 可取消，且订单状态需在白名单内（CREATED / PAID）。
     */
    @PutMapping("/{id}/cancel")
    public Result<Order> userCancel(@RequestHeader("X-User-Id") Long userId,
                                    @PathVariable Long id) {
        return Result.success(orderService.userCancel(userId, id));
    }

    /**
     * 用户端：按订单号更新备注与加急标记（供 AI 客服使用）。
     * 路径 /orders/remark 必须在 /{id} 之前声明，避免被解析为订单 id。
     */
    @PutMapping("/remark")
    public Result<Order> updateRemark(@RequestHeader("X-User-Id") Long userId,
                                      @RequestBody OrderService.RemarkReq req) {
        return Result.success(orderService.updateRemark(userId, req));
    }

    /**
     * 管理端：全部订单列表（仅 ADMIN）。
     * 与用户端「我的订单」 (GET /orders 按 X-User-Id 过滤) 隔离，互不影响。
     *
     * 路径说明：在 @RequestMapping("/orders") 下，方法映射 /admin → 完整路径 = /orders/admin。
     * 网关按 /api/orders/** 路由到本服务并剥离 /api 前缀后，正好命中此处。
     */
    @AdminOnly
    @GetMapping("/admin")
    public Result<PageResult<Order>> adminList(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(required = false) String status) {
        return Result.success(orderService.adminPage(page, size, status));
    }

    /**
     * 管理端：单订单详情（仅 ADMIN）。
     * 必须在 {@link #detail(Long)} 之前注册（路径段 {id} 与 /admin 不冲突，
     * 但与具体规则匹配时 Spring 优先字面 prefix，仍然放在 adminList 之后更安全）。
     */
    @AdminOnly
    @GetMapping("/admin/{id}")
    public Result<Order> adminDetail(@PathVariable Long id) {
        return Result.success(orderService.adminDetail(id));
    }

    /**
     * 管理端：部分字段编辑。仅白名单 status / receiverAddr / note 可写。
     * 其它字段送进来直接被忽略。
     */
    @AdminOnly
    @Idempotent
    @PutMapping("/admin/{id}")
    public Result<Order> adminUpdate(@PathVariable Long id,
                                     @RequestBody OrderService.AdminUpdateReq req) {
        return Result.success(orderService.adminUpdate(id, req));
    }
}
