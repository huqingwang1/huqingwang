package com.logistics.payment.controller;

import com.logistics.payment.entity.Payment;
import com.logistics.payment.service.OrderStatusService;
import com.logistics.payment.service.PaymentService;
import com.logistics.platform.common.AdminOnly;
import com.logistics.platform.common.BizException;
import com.logistics.platform.common.ErrorCode;
import com.logistics.platform.common.Idempotent;
import com.logistics.platform.common.InternalApi;
import com.logistics.platform.common.PageResult;
import com.logistics.platform.common.Result;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

@RestController
@RequestMapping("/pay")
public class PaymentController {

    @Autowired
    private PaymentService paymentService;

    @Autowired
    private OrderStatusService orderStatusService;

    /** 预下单 */
    @Idempotent
    @PostMapping("/prepay")
    public Result<?> prepay(@Valid @RequestBody PrepayReq req) {
        return Result.success(paymentService.prepay(req.orderNo, req.expressNo, req.amount, req.channel));
    }

    /** 发起支付（失败回滚，保证数据一致性） */
    @Idempotent
    @PostMapping("/pay")
    public Result<?> pay(@Valid @RequestBody PayReq req) {
        return Result.success(paymentService.pay(req.orderNo, req.expressNo, req.amount, req.channel));
    }

    /** 异步回调（支付平台通知） */
    @PostMapping("/callback")
    public Result<Void> callback(@RequestParam String orderNo,
                                 @RequestParam BigDecimal amount,
                                 @RequestParam String tradeNo,
                                 @RequestParam String sign) {
        paymentService.callback(orderNo, amount, tradeNo, sign);
        return Result.success();
    }

    /**
     * 退款。
     * 未揽收（CREATED）→ 立即退款完成；已揽收及以后 → 转「退款审核中」，需管理员处理。
     *
     * @param waybillStatusSnapshot 取消/退款发起【之前】的运单状态快照（可选）。
     *        为什么需要：订单取消时 logistics-service 会把运单置为 CANCELLED，
     *        若退款再实时查状态就会变成 CANCELLED→UNKNOWN→误判「需审核」，
     *        导致本来未揽收的单也退不了钱。传快照即可按取消前的真实状态分流。
     */
    @Idempotent
    @PostMapping("/refund")
    public Result<?> refund(@RequestParam String orderNo,
                            @RequestParam(required = false) String reason,
                            @RequestParam(required = false) String waybillStatusSnapshot,
                            @RequestHeader(value = "X-User-Id", required = false) Long userId) {
        return Result.success(paymentService.refund(orderNo, reason, waybillStatusSnapshot, userId));
    }

    /**
     * 管理员强制退款：跳过「是否送达」判断，直接退钱。
     * 用于用户端无法自助退款（已送达转审核）或客服线下协商退款的场景。
     */
    @AdminOnly
    @Idempotent
    @PostMapping("/refund/force")
    public Result<?> forceRefund(@RequestParam String orderNo,
                                 @RequestParam(required = false) String reason,
                                 @RequestParam(required = false) String handler) {
        return Result.success(paymentService.forceRefund(orderNo, reason, handler));
    }

    /**
     * 退款可行性预判（用户端订单详情用）。
     * 让前端按需显示「直接退款」还是「申请退款（需审核）」，不用在前端复刻业务规则。
     */
    @GetMapping("/refund-precheck")
    public Result<?> refundPrecheck(@RequestParam String orderNo) {
        return Result.success(paymentService.refundPrecheck(orderNo));
    }

    /**
     * 管理员审核退款申请。
     * approve=true 同意（→REFUNDED）；approve=false 驳回（回到 PAID）。
     */
    @AdminOnly
    @Idempotent
    @PostMapping("/refund/audit")
    public Result<?> auditRefund(@RequestParam String orderNo,
                                 @RequestParam boolean approve,
                                 @RequestParam(required = false) String remark,
                                 @RequestParam(required = false) String handler) {
        return Result.success(paymentService.auditRefund(orderNo, approve, remark, handler));
    }

    /** 按订单号查支付流水：仅归属用户、管理员或内部服务可看（防普通用户窥探他人支付信息）。 */
    @GetMapping("/{orderNo}")
    public Result<Payment> byOrderNo(@PathVariable String orderNo,
                                     @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                     @RequestHeader(value = "X-User-Roles", required = false) String roles,
                                     @RequestHeader(value = InternalApi.HEADER, required = false) String internalToken) {
        Payment p = paymentService.findByOrderNo(orderNo).orElse(null);
        if (p == null) {
            return Result.fail(404, "该订单暂无支付记录");
        }
        boolean isAdmin = roles != null && roles.contains("ADMIN");
        boolean isInternal = internalToken != null && internalToken.equals(InternalApi.TOKEN);
        Long owner = orderStatusService.ownerByOrderNo(orderNo);
        if (!isAdmin && !isInternal && owner != 0 && (userId == null || !owner.equals(userId))) {
            throw new BizException(ErrorCode.FORBIDDEN, "无权查看他人支付信息");
        }
        return Result.success(p);
    }

    /**
     * 漏账检测（对账核心）：找出「订单已取消但钱还没退」的支付流水。
     *
     * 这类脏数据正是"用户看到已取消但钱被扣着、又没有退款记录"的根因，
     * 光看 payment 自己的状态机查不出来 —— 必须反查 order-service 的订单状态。
     * 正常流程下取消会自动联动退款，所以这里命中即为异常，需要人工补退。
     */
    @AdminOnly
    @GetMapping("/leak-audit")
    public Result<?> leakAudit() {
        return Result.success(paymentService.leakAudit());
    }

    /**
     * 漏账补退：对 leak-audit 命中的订单强制退款（管理员兜底操作）。
     * 与 forceRefund 的区别：forceRefund 需要管理员指定订单号，这里直接批量处理。
     */
    @AdminOnly
    @PostMapping("/leak-audit/fix")
    public Result<?> fixLeaks(@RequestParam(required = false) String orderNo,
                              @RequestParam(required = false) String handler) {
        return Result.success(paymentService.fixLeaks(orderNo, handler));
    }

    /** 每日对账（含退款金额与漏账检测）。仅管理员。 */
    @AdminOnly
    @GetMapping("/reconcile")
    public Result<?> reconcile(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return Result.success(paymentService.reconcile(date));
    }

    /** 支付流水列表（管理端，分页） */
    @AdminOnly
    @GetMapping
    public Result<PageResult<Payment>> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        return Result.success(paymentService.page(page, size));
    }

    public static class PrepayReq {
        public String orderNo;
        public String expressNo;
        public BigDecimal amount;
        public String channel;
    }

    public static class PayReq {
        public String orderNo;
        public String expressNo;
        public BigDecimal amount;
        public String channel;
    }
}
