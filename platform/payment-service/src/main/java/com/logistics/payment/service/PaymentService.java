package com.logistics.payment.service;

import com.logistics.payment.entity.Payment;
import com.logistics.payment.repository.PaymentRepository;
import com.logistics.platform.common.BizException;
import com.logistics.platform.common.PageResult;
import com.logistics.platform.common.ErrorCode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

/**
 * 支付业务：预下单 / 异步回调验签 / 退款 / 每日对账。
 */
@Service
public class PaymentService {

    @Autowired
    private PaymentRepository paymentRepository;

    @Autowired
    private WaybillStatusService waybillStatusService;

    @Autowired
    private OrderStatusService orderStatusService;

    @Autowired
    private PaymentNoticeService paymentNoticeService;

    @Autowired
    private OrderCancelService orderCancelService;

    @Value("${payment.platform-key:mock-platform-key-2026}")
    private String platformKey;

    /** 预下单：创建 PENDING 流水，返回 mock 支付码（天然幂等：同订单号重复预下单返回已有流水） */
    @Transactional(rollbackFor = Exception.class)
    public Payment prepay(String orderNo, String expressNo, BigDecimal amount, String channel) {
        Optional<Payment> existing = paymentRepository.findByOrderNo(orderNo);
        if (existing.isPresent()) {
            return existing.get();
        }
        Payment p = new Payment();
        p.setOrderNo(orderNo);
        p.setExpressNo(expressNo);
        p.setAmount(amount);
        p.setChannel(channel == null ? "MOCK" : channel);
        p.setStatus("PENDING");
        return paymentRepository.save(p);
    }

    /**
     * 发起支付（带事务一致性保证，天然幂等 by orderNo）。
     * 流程：① 查重（已支付/进行中直返，绝不重复扣款）-> ② 落 PENDING 流水 -> ③ 调用支付平台扣款 -> ④ 扣款成功推进 PAID。
     * 任一环节失败（如平台扣款失败 / 参数非法）整体回滚，数据库不会残留 PENDING 脏数据。
     */
    @Transactional(rollbackFor = Exception.class)
    public Payment pay(String orderNo, String expressNo, BigDecimal amount, String channel) {
        if (orderNo == null || orderNo.isBlank()) {
            throw new BizException("订单号不能为空");
        }
        // 天然幂等：同订单号已存在流水 → 幂等返回，避免重复扣款。
        // PAID  = 已付过，直接返回；PENDING = 预下单后未付，继续走下面的扣款流程推进为 PAID。
        Optional<Payment> existing = paymentRepository.findByOrderNo(orderNo);
        if (existing.isPresent()) {
            Payment e = existing.get();
            if ("PAID".equals(e.getStatus())) {
                return e;                       // 已支付：幂等返回，绝不重复扣款
            }
            if ("REFUNDED".equals(e.getStatus())) {
                throw new BizException(ErrorCode.FORBIDDEN, "该订单已退款，不可重复支付");
            }
            if ("PENDING".equals(e.getStatus())) {
                // 预下单已生成流水但未支付 → 继续扣款（补齐 expressNo / amount 以防预下单时缺失）
                if (expressNo != null && !expressNo.isBlank() && e.getExpressNo() == null) {
                    e.setExpressNo(expressNo);
                }
                if (amount != null && amount.compareTo(BigDecimal.ZERO) > 0) {
                    e.setAmount(amount);
                }
                if (!mockPlatformCharge(orderNo, e.getAmount(), channel)) {
                    throw new BizException("支付平台扣款失败");
                }
                e.setStatus("PAID");
                e.setTradeNo("MOCK" + System.nanoTime());
                e.setPaidAt(LocalDateTime.now());
                Payment saved0 = paymentRepository.save(e);
                notifyAfterCommit("PAY_SUCCESS", saved0, null);
                return saved0;
            }
            throw new BizException("该订单支付状态异常：" + e.getStatus());
        }
        // ① 先落一笔 PENDING 流水
        Payment p = new Payment();
        p.setOrderNo(orderNo);
        p.setExpressNo(expressNo);
        p.setAmount(amount);
        p.setChannel(channel == null ? "MOCK" : channel);
        p.setStatus("PENDING");
        Payment saved;
        try {
            saved = paymentRepository.save(p);
        } catch (DataIntegrityViolationException ex) {
            // 并发兜底：unique(order_no) 冲突说明另一请求已插入同号流水，返回已有记录
            Optional<Payment> dup = paymentRepository.findByOrderNo(orderNo);
            if (dup.isPresent()) return dup.get();
            throw ex;
        }

        // ② 调用支付平台扣款（mock）。失败直接抛异常 -> Spring 回滚上面插入的 PENDING 记录
        if (!mockPlatformCharge(orderNo, amount, channel)) {
            throw new BizException("支付平台扣款失败，事务已回滚");
        }

        // ③ 扣款成功，推进状态（仍在同一个事务内）
        saved.setStatus("PAID");
        saved.setTradeNo("MOCK" + System.nanoTime());
        saved.setPaidAt(LocalDateTime.now());
        Payment result = paymentRepository.save(saved);
        notifyAfterCommit("PAY_SUCCESS", result, null);
        return result;
    }

    /** 模拟支付平台扣款：金额非法或 channel=FAIL 视为失败 */
    private boolean mockPlatformCharge(String orderNo, BigDecimal amount, String channel) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            return false;
        }
        if ("FAIL".equalsIgnoreCase(channel)) {
            return false;
        }
        return true;
    }

    /**
     * 异步回调：支付平台通知。演示用 sign = md5(orderNo|amount|key) 验签。
     */
    @Transactional(rollbackFor = Exception.class)
    public void callback(String orderNo, BigDecimal amount, String tradeNo, String sign) {
        String expect = md5(orderNo + "|" + amount + "|" + platformKey);
        if (!expect.equalsIgnoreCase(sign)) {
            throw new BizException("回调验签失败");
        }
        Payment p = paymentRepository.findByOrderNo(orderNo)
                .orElseThrow(() -> new BizException("订单不存在"));
        if (!"PENDING".equals(p.getStatus())) {
            return; // 幂等：已处理
        }
        p.setStatus("PAID");
        p.setTradeNo(tradeNo);
        p.setPaidAt(LocalDateTime.now());
        Payment saved = paymentRepository.save(p);
        notifyAfterCommit("PAY_SUCCESS", saved, null);
        // 真实场景：此处通知 order/logistics 触发发货（物流状态推进）
    }

    /**
     * 退款：按【快递是否已揽收】分流。
     *
     * <pre>
     * 未揽收（CREATED）        → 用户自助退款，直接 PAID → REFUNDED（立即到账）
     *   已揽收及以后（COLLECTED / TRANSPORT / DISPATCH / SIGNED / EXCEPTION / UNKNOWN）
     *                         → 用户提交申请，进入 REFUNDING 等管理员审核
     *                           管理员同意 → REFUNDED；驳回 → 回滚 PAID
     * </pre>
     *
     * 这样设计的现实原因：快递一旦离开仓库进入实际配送，包裹去向就不可控，
     * 直接退钱容易被薅羊毛（拿到货再退款），所以必须人工确认。
     *
     * @param waybillStatusSnapshot 退款发起【之前】的运单状态快照（可选）。
     *        订单取消场景下 logistics 已把运单置为 CANCELLED，实时查会误判需审核，
     *        因此允许调用方传入取消前的真实状态来分流。
     */
    @Transactional(rollbackFor = Exception.class)
    public Payment refund(String orderNo, String reason, String waybillStatusSnapshot, Long currentUserId) {
        Payment p = paymentRepository.findByOrderNo(orderNo)
                .orElseThrow(() -> new BizException("订单不存在"));
        // P0-1 归属校验：仅订单归属人可发起自助退款；非本人或无身份头则拒绝，杜绝跨用户越权退款
        Long ownerId = orderStatusService.ownerByOrderNo(orderNo);
        if (ownerId != 0 && (currentUserId == null || !ownerId.equals(currentUserId))) {
            throw new BizException(ErrorCode.FORBIDDEN, "无权操作他人订单");
        }
        // 天然幂等：已退款 → 直接返回已有流水，不重复退款
        if ("REFUNDED".equals(p.getStatus())) {
            return p;
        }
        // 已在审核中 → 幂等返回，不重复受理
        if ("REFUNDING".equals(p.getStatus())) {
            return p;
        }
        if (!"PAID".equals(p.getStatus())) {
            throw new BizException("仅已支付订单可退款");
        }

        // 关键分流：优先用快照（取消前状态），没有才实时查
        String waybillStatus = (waybillStatusSnapshot != null && !waybillStatusSnapshot.isBlank())
                ? waybillStatusSnapshot.trim().toUpperCase()
                : waybillStatusService.statusByOrderNo(orderNo);
        p.setWaybillStatusAtApply(waybillStatus);
        p.setRefundReason(reason);
        p.setRefundAmount(p.getAmount());

        if (waybillStatusService.needAudit(waybillStatus)) {
            // 已揽收及以后 → 转为「待管理员审核」，不立即退钱
            p.setStatus("REFUNDING");
            p.setRefundAppliedAt(LocalDateTime.now());
            Payment saved1 = paymentRepository.save(p);
            notifyAfterCommit("REFUND_APPLIED", saved1, null);
            return saved1;
        }

        // 未揽收 → 自助退款直接完成
        p.setStatus("REFUNDED");
        p.setRefundHandledAt(LocalDateTime.now());
        p.setRefundHandler("SELF(未揽收自助)");
        Payment saved2 = paymentRepository.save(p);
        notifyAfterCommit("REFUND_COMPLETED", saved2, "未揽收自助退款");
        return saved2;
    }

    /**
     * 管理员强制退款：跳过「是否送达」判断，直接退钱。
     * 管理端「退款」按钮走这里 —— 管理员有最终裁量权，不必再点一次审核。
     */
    @Transactional(rollbackFor = Exception.class)
    public Payment forceRefund(String orderNo, String reason, String handler) {
        Payment p = paymentRepository.findByOrderNo(orderNo)
                .orElseThrow(() -> new BizException("订单不存在"));
        if ("REFUNDED".equals(p.getStatus())) {
            return p;   // 已退款，幂等
        }
        // 处于审核中 → 记为管理员直接同意退款，留档处理人与备注
        if ("REFUNDING".equals(p.getStatus())) {
            p.setStatus("REFUNDED");
            p.setRefundHandledAt(LocalDateTime.now());
            p.setRefundHandler(handler == null ? "admin(直接退款)" : handler + "(直接退款)");
            p.setRefundRemark(reason);
            p.setRefundAmount(p.getAmount());
            Payment saved = paymentRepository.save(p);
            notifyAfterCommit("REFUND_COMPLETED", saved, reason);
            return saved;
        }
        if (!"PAID".equals(p.getStatus())) {
            throw new BizException("仅已支付或待审核的订单可退款");
        }
        p.setStatus("REFUNDED");
        p.setRefundReason(reason);
        p.setRefundAmount(p.getAmount());
        p.setRefundHandledAt(LocalDateTime.now());
        p.setRefundHandler(handler == null ? "admin(直接退款)" : handler + "(直接退款)");
        Payment saved2 = paymentRepository.save(p);
        notifyAfterCommit("REFUND_COMPLETED", saved2, reason);
        return saved2;
    }

    /**
     * 管理员审核退款申请。
     *
     * @param approve true=同意退款，false=驳回（回到 PAID）
     */
    @Transactional(rollbackFor = Exception.class)
    public Payment auditRefund(String orderNo, boolean approve, String remark, String handler) {
        Payment p = paymentRepository.findByOrderNo(orderNo)
                .orElseThrow(() -> new BizException("订单不存在"));
        if ("REFUNDED".equals(p.getStatus())) {
            return p;   // 已退款，幂等
        }
        if (!"REFUNDING".equals(p.getStatus())) {
            throw new BizException("该订单没有待审核的退款申请");
        }
        p.setRefundHandledAt(LocalDateTime.now());
        p.setRefundHandler(handler == null ? "admin" : handler);
        p.setRefundRemark(remark);
        if (approve) {
            p.setStatus("REFUNDED");
        } else {
            p.setStatus("PAID");   // 驳回：用户仍保有该笔支付记录
        }
        Payment saved = paymentRepository.save(p);
        notifyAfterCommit(approve ? "REFUND_APPROVED" : "REFUND_REJECTED", saved, remark);
        return saved;
    }

    /** 按订单号查支付流水（Optional.empty = 该订单未支付） */
    public Optional<Payment> findByOrderNo(String orderNo) {
        if (orderNo == null || orderNo.isBlank()) return Optional.empty();
        return paymentRepository.findByOrderNo(orderNo);
    }

    /**
     * 退款可行性预判（用户端按钮用）。
     * 返回当前运单状态 + 是否已送达 + 面向用户的提示文案，
     * 让前端能把「申请退款（需审核）」和「直接退款」区分开，不用自己猜。
     */
    public Map<String, Object> refundPrecheck(String orderNo) {
        String st = waybillStatusService.statusByOrderNo(orderNo);
        boolean needAudit = waybillStatusService.needAudit(st);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("orderNo", orderNo);
        m.put("waybillStatus", st);
        m.put("delivered", needAudit);
        m.put("needAudit", needAudit);
        m.put("hint", needAudit
                ? waybillStatusService.deliveredHint(st)
                : "快递尚未揽收，可直接申请退款");
        return m;
    }

    /** 退款状态中文名（前端/管理端共用） */
    public static String statusCn(String status) {
        if (status == null) return "未知";
        return switch (status) {
            case "PENDING" -> "待支付";
            case "PAID" -> "已支付";
            case "REFUNDING" -> "退款审核中";
            case "REFUNDED" -> "已退款";
            default -> status;
        };
    }

    /** 支付流水列表（管理端查看全部支付记录，按创建时间倒序） */
    public List<Payment> list() {
        List<Payment> all = paymentRepository.findAll();
        all.sort((a, b) -> {
            LocalDateTime ta = a.getCreatedAt() != null ? a.getCreatedAt() : LocalDateTime.MIN;
            LocalDateTime tb = b.getCreatedAt() != null ? b.getCreatedAt() : LocalDateTime.MIN;
            return tb.compareTo(ta);
        });
        return all;
    }

    /** 支付流水列表分页（复用 list() 的创建时间倒序）。page/size 均为 1 基。 */
    public PageResult<Payment> page(int page, int size) {
        int p = Math.max(1, page);
        int s = Math.min(100, Math.max(1, size));
        return PageResult.fromList(this.list(), p, s);
    }

    /**
     * 漏账检测：找出「订单已取消 / 运单已取消，但支付流水仍是 PAID（钱没退）」的脏数据。
     *
     * <p>为什么 payment 自己查不出来：取消订单的动作在 order-service，
     * 而 payment 的状态机只有 refund() 被调用才会离开 PAID。
     * 如果取消链路断掉（服务异常/代码漏调/历史数据），两边就永远不一致。
     * 所以必须反查 order + logistics 的真实状态做交叉校验。</p>
     *
     * <p>这是「保证没有漏账」的兜底闸门：正常流程下自动退款，
     * 这里命中即为异常，需管理员走 fixLeaks 补退。</p>
     */
    public Map<String, Object> leakAudit() {
        List<Payment> paid = paymentRepository.findAll().stream()
                .filter(p -> "PAID".equals(p.getStatus()))
                .toList();
        List<Map<String, Object>> leaks = new ArrayList<>();
        for (Payment p : paid) {
            String orderStatus = orderStatusService.statusByOrderNo(p.getOrderNo());
            String waybillStatus = waybillStatusService.statusByOrderNo(p.getOrderNo());
            boolean orderCancelled = "CANCELLED".equals(orderStatus);
            boolean waybillCancelled = "CANCELLED".equals(waybillStatus);
            if (orderCancelled || waybillCancelled) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("orderNo", p.getOrderNo());
                item.put("expressNo", p.getExpressNo());
                item.put("amount", p.getAmount());
                item.put("tradeNo", p.getTradeNo());
                item.put("paidAt", p.getPaidAt());
                item.put("orderStatus", orderStatus);
                item.put("waybillStatus", waybillStatus);
                item.put("reason", orderCancelled ? "订单已取消但未退款" : "运单已取消但未退款");
                leaks.add(item);
            }
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("scanned", paid.size());
        m.put("leakCount", leaks.size());
        m.put("leakAmount", leaks.stream().map(x -> (BigDecimal) x.get("amount"))
                .reduce(BigDecimal.ZERO, BigDecimal::add));
        m.put("leaks", leaks);
        return m;
    }

    /** 漏账补退：管理员对 leak-audit 命中的订单强制退款。orderNo 为空则批量处理全部。 */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> fixLeaks(String orderNo, String handler) {
        List<Map<String, Object>> leaks = (List<Map<String, Object>>) leakAudit().get("leaks");
        List<String> fixed = new ArrayList<>();
        List<String> failed = new ArrayList<>();
        for (Map<String, Object> item : leaks) {
            String no = String.valueOf(item.get("orderNo"));
            if (orderNo != null && !orderNo.isBlank() && !orderNo.equals(no)) continue;
            try {
                forceRefund(no, "漏账补退：" + item.get("reason"),
                        handler == null ? "admin(漏账补退)" : handler + "(漏账补退)");
                fixed.add(no);
            } catch (Exception e) {
                failed.add(no + "(" + e.getMessage() + ")");
            }
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("fixed", fixed);
        m.put("failed", failed);
        m.put("fixedCount", fixed.size());
        return m;
    }

    /** 每日对账：本地 PAID 流水 vs 模拟平台账单 + 退款金额 + 漏账检测，返回差异 */
    public ReconcileResult reconcile(LocalDate date) {
        List<Payment> localPaid = paymentRepository.findAll().stream()
                .filter(p -> "PAID".equals(p.getStatus()) && p.getPaidAt() != null
                        && p.getPaidAt().toLocalDate().equals(date))
                .toList();

        BigDecimal localSum = localPaid.stream().map(Payment::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        // 模拟平台账单：与本地一致（真实应调用支付平台对账文件）
        BigDecimal platformSum = localSum;

        // 当日退款：按退款完成时间统计（含自助与管理员审核通过两种来源）
        List<Payment> refundedToday = paymentRepository.findAll().stream()
                .filter(p -> "REFUNDED".equals(p.getStatus()) && p.getRefundHandledAt() != null
                        && p.getRefundHandledAt().toLocalDate().equals(date))
                .toList();
        BigDecimal refundSum = refundedToday.stream()
                .map(p -> p.getRefundAmount() != null ? p.getRefundAmount() : p.getAmount())
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        // 待审核退款：进入 REFUNDING 但尚未处理，金额未真正流出，属于潜在负债
        BigDecimal pendingRefundSum = paymentRepository.findAll().stream()
                .filter(p -> "REFUNDING".equals(p.getStatus()))
                .map(p -> p.getRefundAmount() != null ? p.getRefundAmount() : p.getAmount())
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        long pendingRefundCount = paymentRepository.findAll().stream()
                .filter(p -> "REFUNDING".equals(p.getStatus())).count();

        List<String> diffs = new ArrayList<>();
        if (localSum.compareTo(platformSum) != 0) {
            diffs.add("金额不一致：本地=" + localSum + " 平台=" + platformSum);
        }
        // 漏账检测并入对账差异 —— 有漏账就不算「对账一致」
        Map<String, Object> leak = leakAudit();
        int leakCount = (int) leak.get("leakCount");
        if (leakCount > 0) {
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> leakList = (List<Map<String, Object>>) leak.get("leaks");
            for (Map<String, Object> item : leakList) {
                diffs.add("漏账：" + item.get("orderNo") + " " + item.get("reason")
                        + "，金额 ¥" + item.get("amount"));
            }
        }
        return new ReconcileResult(date, localPaid.size(), platformSum, diffs,
                refundSum, refundedToday.size(), pendingRefundSum, pendingRefundCount, leakCount);
    }

    // ---- 站内通知（事务提交后才发，见notifyAfterCommit）----

    /**
     * 登记一条支付/退款站内通知，**在事务真正提交之后**才推送。
     *
     * <p>为什么必须 afterCommit：{@code @Transactional} 方法里直接发通知，
     * 若随后任何一步抛异常导致回滚，用户就会收到一条「已退款」的假通知 ——
     * 这正是本项目反复踩的「AI/通知说已完成，后端其实没做」那类坑的同款变体。
     * Spring 的 {@code TransactionSynchronization.afterCommit} 只在提交成功后触发。</p>
     *
     * <p>无事务上下文时（如从非事务方法直接调）退化为立即发送。</p>
     *
     * @param event  PAY_SUCCESS / REFUND_APPLIED / REFUND_APPROVED / REFUND_REJECTED / REFUND_COMPLETED
     */
    private void notifyAfterCommit(String event, Payment p, String remark) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            dispatchNotice(event, p, remark);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(
                new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        dispatchNotice(event, p, remark);
                    }
                });
    }

    private void dispatchNotice(String event, Payment p, String remark) {
        switch (event) {
            case "PAY_SUCCESS" -> paymentNoticeService.notifyPaid(p);
            case "REFUND_APPLIED" -> paymentNoticeService.notifyRefundApplied(p);
            case "REFUND_APPROVED" -> paymentNoticeService.notifyRefundApproved(p, remark);
            case "REFUND_REJECTED" -> paymentNoticeService.notifyRefundRejected(p, remark);
            case "REFUND_COMPLETED" -> paymentNoticeService.notifyRefundCompleted(p, remark);
            default -> { /* 未知事件忽略，不影响资金流程 */ }
        }
        // ★ 退款真正落地（REFUNDED）时，把订单与运单一并置为已取消。
        //   事故背景：退款只改了 payment 一侧，运单仍停在 CREATED，
        //   AI 查快递看到 CREATED 就播报「运输中」—— 用户已退款却被告知还在送。
        //   在这里统一兜住，保证 pay()/forceRefund()/auditRefund() 三条路径都覆盖。
        if ("REFUND_COMPLETED".equals(event) || "REFUND_APPROVED".equals(event)) {
            syncCancelOrderAndWaybill(p.getOrderNo());
        }
    }

    /**
     * 退款成功后同步把订单与运单置为 CANCELLED。
     *
     * <p>失败只记 warn：**绝不因为同步失败而回滚资金事务** ——
     * 钱已经退了是既成事实，回滚只会让用户既没货也没钱。
     * 同步失败的脏数据由对账模块的「漏账检测」兜底发现并由人工处理。</p>
     */
    private void syncCancelOrderAndWaybill(String orderNo) {
        if (orderNo == null || orderNo.isBlank()) return;
        try {
            // 详细日志（含每步返回值与失败原因）在 OrderCancelService 内部打印
            orderCancelService.cancel(orderNo, "退款完成，系统自动取消订单与运单");
        } catch (Exception e) {
            System.err.println("[sync-cancel] orderNo=" + orderNo
                    + " 同步取消失败 " + e + "（资金已退，不回滚，交给对账兜底）");
        }
    }

    private String md5(String s) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("MD5");
            byte[] b = md.digest(s.getBytes());
            StringBuilder sb = new StringBuilder();
            for (byte x : b) sb.append(String.format("%02x", x));
            return sb.toString();
        } catch (Exception e) {
            throw new BizException("签名计算失败");
        }
    }

    // ---- DTO ----
    public static class ReconcileResult {
        public LocalDate date;
        /** 当日已支付笔数 */
        public long count;
        /** 当日已支付总额 */
        public BigDecimal total;
        /** 差异明细（含漏账） */
        public List<String> diffs;
        /** 当日退款总额 */
        public BigDecimal refundTotal;
        /** 当日退款笔数 */
        public long refundCount;
        /** 待审核退款金额（未真正流出，属潜在负债） */
        public BigDecimal pendingRefundTotal;
        /** 待审核退款笔数 */
        public long pendingRefundCount;
        /** 漏账笔数（订单/运单已取消但钱未退） */
        public long leakCount;

        public ReconcileResult(LocalDate date, long count, BigDecimal total, List<String> diffs,
                               BigDecimal refundTotal, long refundCount,
                               BigDecimal pendingRefundTotal, long pendingRefundCount,
                               long leakCount) {
            this.date = date;
            this.count = count;
            this.total = total;
            this.diffs = diffs;
            this.refundTotal = refundTotal;
            this.refundCount = refundCount;
            this.pendingRefundTotal = pendingRefundTotal;
            this.pendingRefundCount = pendingRefundCount;
            this.leakCount = leakCount;
        }

        /** 对账是否通过：无差异且无漏账 */
        public boolean isBalanced() {
            return diffs == null || diffs.isEmpty();
        }
    }
}
