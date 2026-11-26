package com.logistics.order.service;

import com.logistics.order.entity.Order;
import com.logistics.order.repository.OrderRepository;
import com.logistics.platform.common.BizException;
import com.logistics.platform.common.InternalApi;
import com.logistics.platform.common.ErrorCode;
import com.logistics.platform.common.PageResult;
import com.logistics.platform.common.Result;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Optional;

/**
 * 下单：预估运费 -> 落库 -> 调用 logistics-service 生成运单。
 */
@Slf4j
@Service
public class OrderService {

    @Autowired
    private OrderRepository orderRepository;

    /**
     * 调用 logistics-service 用的是**直连** RestTemplate（不带 @LoadBalanced）。
     *
     * ⚠️ 踩过的坑：原来注入的是 @LoadBalanced 的 restTemplate，而 logisticsUrl 是
     *    http://127.0.0.1:8084 —— LB 会把URL 里的 127.0.0.1 当成 Nacos **服务名**去查，
     *    报 `No instances available for 127.0.0.1`，导致生成运单失败、订单降级为待补单。
     */
    @Autowired
    @Qualifier("directRestTemplate")
    private RestTemplate restTemplate;

    @Value("${order.base-fee:8}")
    private BigDecimal baseFee;

    @Value("${order.per-kg-fee:5}")
    private BigDecimal perKgFee;

    @Value("${order.logistics-service-url:http://127.0.0.1:8084}")
    private String logisticsUrl;

    /** 内部服务调用 logistics 时统一带上内部令牌头（P0-2）。 */
    private <T> HttpEntity<T> internalEntity(T body) {
        HttpHeaders h = new HttpHeaders();
        h.set(InternalApi.HEADER, InternalApi.TOKEN);
        return new HttpEntity<>(body, h);
    }

    /** 预估运费（不含动态区域/时效系数，演示用） */
    public BigDecimal estimateFee(BigDecimal weight) {
        if (weight == null || weight.compareTo(BigDecimal.ZERO) <= 0) {
            weight = BigDecimal.ONE;
        }
        return baseFee.add(perKgFee.multiply(weight)).setScale(2, RoundingMode.HALF_UP);
    }

    @Transactional
    public CreateResult create(Long userId, CreateReq req) {
        // 客户端可传 orderNo（前端每次提交生成、重试复用）作为天然幂等键；
        // 未传则由服务端生成。
        String orderNo = (req.orderNo != null && !req.orderNo.isBlank())
                ? req.orderNo
                : "NO" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"))
                    + (System.nanoTime() % 1000);

        // 天然幂等：同号且属于本人 → 直接返回已有订单，彻底避免重复下单
        Optional<Order> existing = orderRepository.findByOrderNo(orderNo);
        if (existing.isPresent()) {
            Order e = existing.get();
            if (!e.getUserId().equals(userId)) {
                throw new BizException(ErrorCode.FORBIDDEN, "订单号不属于当前用户");
            }
            CreateResult replay = new CreateResult();
            replay.order = e;
            replay.replayed = true;
            return replay;
        }

        BigDecimal fee = estimateFee(req.weight);
        Order o = new Order();
        o.setUserId(userId);
        o.setOrderNo(orderNo);
        o.setSenderName(req.senderName);
        o.setSenderPhone(req.senderPhone);
        o.setSenderAddr(req.senderAddr);
        o.setReceiverName(req.receiverName);
        o.setReceiverPhone(req.receiverPhone);
        o.setReceiverAddr(req.receiverAddr);
        o.setGoodsDesc(req.goodsDesc);
        o.setWeight(req.weight);
        o.setFee(fee);
        // 下单备注（用户/AI 客服填写）与加急标记：空备注视为无、urgent 显式置位（null→false）
        o.setRemark(req.remark != null ? req.remark.trim() : null);
        o.setUrgent(Boolean.TRUE.equals(req.urgent));
        o.setStatus("CREATED");
        Order saved;
        try {
            saved = orderRepository.save(o);
        } catch (DataIntegrityViolationException ex) {
            // 并发兜底：unique 冲突说明另一请求已插入同号订单，返回已有记录
            Optional<Order> dup = orderRepository.findByOrderNo(orderNo);
            if (dup.isPresent()) {
                CreateResult replay = new CreateResult();
                replay.order = dup.get();
                replay.replayed = true;
                return replay;
            }
            throw ex;
        }

        // 调用 logistics-service 生成运单（失败不影响订单落库，可后续重试）
        // 注意：logistics-service 返回的是统一包装体 Result<Waybill>，
        // 直接用 WaybillResp.class 反序列化会让 expressNo 恒为 null，必须解包 data。
        try {
            ResponseEntity<Result<WaybillResp>> resp = restTemplate.exchange(
                    logisticsUrl + "/waybills",
                    HttpMethod.POST,
                    internalEntity(new WaybillReq(saved.getId(), userId, saved.getOrderNo(), req.receiverName,
                            req.receiverPhone, req.receiverAddr, req.goodsDesc, req.weight,
                            Boolean.TRUE.equals(req.urgent), req.remark)),
                    new ParameterizedTypeReference<Result<WaybillResp>>() {
                    });
            Result<WaybillResp> body = resp.getBody();
            WaybillResp data = body == null ? null : body.getData();
            if (data != null && data.expressNo != null) {
                saved.setExpressNo(data.expressNo);
                saved.setStatus("WAYBILL_CREATED");
            } else {
                saved.setStatus("WAYBILL_PENDING");
            }
        } catch (Exception e) {
            // logistics 不可用时标记待补单，由后续重试补偿
            log.warn("创建运单失败，订单 {} 转入待补单：{}", saved.getOrderNo(), e.getMessage());
            saved.setStatus("WAYBILL_PENDING");
        }
        CreateResult result = new CreateResult();
        result.order = orderRepository.save(saved);
        return result;
    }

    public Order detail(Long id) {
        return orderRepository.findById(id).orElseThrow(() -> new BizException("订单不存在"));
    }

    /** 统计：当前用户的订单总数（供 user-service 聚合） */
    public long countByUser(Long userId) {
        return orderRepository.findByUserId(userId).size();
    }

    /**
     * 用户端：仅 owner 可读。ADMIN 可读所有（保持 adminDetail 语义）。
     */
    public Order detailForUser(Long userId, boolean isAdmin, Long id) {
        Order o = detail(id);
        if (!isAdmin && !o.getUserId().equals(userId)) {
            throw new BizException(ErrorCode.FORBIDDEN, "无权查看他人订单");
        }
        return o;
    }

    public java.util.List<Order> listByUser(Long userId) {
        return orderRepository.findByUserId(userId);
    }

    /** 管理端：返回全部订单（管理员视图，按创建时间倒序）。 */
    public java.util.List<Order> listAll() {
        return orderRepository.findAll();
    }

    /** 管理端：订单列表分页（按创建时间倒序）。page/size 均为 1 基；status 为空表示全部。 */
    public PageResult<Order> adminPage(int page, int size, String status) {
        int p = Math.max(1, page);
        int s = Math.min(100, Math.max(1, size));
        org.springframework.data.domain.PageRequest pr = org.springframework.data.domain.PageRequest.of(p - 1, s,
                org.springframework.data.domain.Sort.by(
                        org.springframework.data.domain.Sort.Direction.DESC, "createdAt"));
        org.springframework.data.domain.Page<Order> pg;
        if (status == null || status.isBlank()) {
            pg = orderRepository.findAll(pr);
        } else if ("COMPLETED".equalsIgnoreCase(status)) {
            // 「已完成」聚合：已支付 或 已建运单
            pg = orderRepository.findByStatusIn(java.util.List.of("PAID", "WAYBILL_CREATED"), pr);
        } else {
            pg = orderRepository.findByStatus(status.toUpperCase(), pr);
        }
        return PageResult.fromPage(pg.getTotalElements(), pg.getContent(), p, s);
    }

    /**
     * 管理端：按 id 取单订单详情。已存在 {@link #detail(Long)}，但此处显式提供 ADMIN 语义，
     * 避免日后区分用户端权限时被误用。
     */
    public Order adminDetail(Long id) {
        return detail(id);
    }

    /**
     * 用户端：编辑订单白名单字段（receiverName / receiverPhone / receiverAddr / note）。
     * - 仅 owner 可改（X-User-Id == order.userId）
     * - 仅 {CREATED, PAID, WAYBILL_PENDING, WAYBILL_CREATED} 可改。
     *   包含 WAYBILL_CREATED 是为了让用户在"运单刚生成/未揽件"前能改地址；
     *   CANCELLED 终态不允许；后续如引入"已揽件/在途"状态，需把新状态移出白名单并加物流回调同步。
     */
    @Transactional
    public Order userUpdate(Long userId, Long id, UserUpdateReq req) {
        Order o = detail(id);
        if (!o.getUserId().equals(userId)) {
            throw new BizException(ErrorCode.FORBIDDEN, "无权修改他人订单");
        }
        if (!USER_EDITABLE_STATUS.contains(o.getStatus())) {
            throw new BizException(ErrorCode.PARAM_INVALID,
                    "当前状态（" + o.getStatus() + "）不允许编辑收件信息");
        }
        if (req.receiverName != null && !req.receiverName.isBlank()) {
            o.setReceiverName(req.receiverName.trim());
        }
        if (req.receiverPhone != null && !req.receiverPhone.isBlank()) {
            o.setReceiverPhone(req.receiverPhone.trim());
        }
        if (req.receiverAddr != null && !req.receiverAddr.isBlank()) {
            o.setReceiverAddr(req.receiverAddr.trim());
        }
        if (req.note != null) {
            // 用户备注：允许空串（视为清空），但不允许超长
            String trimmed = req.note.trim();
            if (trimmed.length() > 500) {
                throw new BizException(ErrorCode.PARAM_INVALID, "备注长度超过 500 字");
            }
            o.setNote(trimmed);
        }
        o.setUpdatedAt(LocalDateTime.now());
        return orderRepository.save(o);
    }

    /**
     * 用户端：取消订单。
     * - 仅 owner 可取消
     * - 仅 {CREATED, PAID} 可取消（CANCELLED 已取消、WAYBILL_CREATED 已发货不允许在线取消 — 需走工单）
     */
    @Transactional
    public Order userCancel(Long userId, Long id) {
        Order o = detail(id);
        if (!o.getUserId().equals(userId)) {
            throw new BizException(ErrorCode.FORBIDDEN, "无权取消他人订单");
        }
        if (!USER_CANCELLABLE_STATUS.contains(o.getStatus())) {
            throw new BizException(ErrorCode.PARAM_INVALID,
                    "当前状态（" + o.getStatus() + "）不允许在线取消");
        }
        o.setStatus("CANCELLED");
        o.setUpdatedAt(LocalDateTime.now());
        Order saved = orderRepository.save(o);

        // 订单取消后同步把运单也标记为已取消，防止 AI 查询运单时仍看到"已下单"
        if (saved.getExpressNo() != null && !saved.getExpressNo().isBlank()) {
            try {
                restTemplate.exchange(
                        logisticsUrl + "/waybills/" + saved.getExpressNo() + "/cancel",
                        HttpMethod.PUT,
                        internalEntity(null),
                        new ParameterizedTypeReference<Result<WaybillResp>>() {
                        });
            } catch (Exception e) {
                // 同步失败只记日志，不影响订单主流程；后续可在管理端手动同步
                log.warn("同步取消运单到 logistics-service 失败：{} -> {}", saved.getOrderNo(), e.getMessage());
            }
        }
        return saved;
    }

    /**
     * 用户端：按订单号更新备注与加急标记（供 AI 客服「这个给我备注加急」使用）。
     * - 仅 owner 可改
     * - 仅 USER_EDITABLE_STATUS 状态可改
     */
    @Transactional
    public Order updateRemark(Long userId, RemarkReq req) {
        if (req == null || req.orderNo == null || req.orderNo.isBlank()) {
            throw new BizException(ErrorCode.PARAM_INVALID, "订单号不能为空");
        }
        Order o = orderRepository.findByOrderNo(req.orderNo.trim())
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "订单不存在"));
        if (!o.getUserId().equals(userId)) {
            throw new BizException(ErrorCode.FORBIDDEN, "无权修改他人订单");
        }
        if (!USER_EDITABLE_STATUS.contains(o.getStatus())) {
            throw new BizException(ErrorCode.PARAM_INVALID,
                    "当前状态（" + o.getStatus() + "）不允许编辑备注/加急");
        }
        if (req.remark != null) {
            String trimmed = req.remark.trim();
            if (trimmed.length() > 500) {
                throw new BizException(ErrorCode.PARAM_INVALID, "备注长度超过 500 字");
            }
            o.setRemark(trimmed);
        }
        if (req.urgent != null) {
            o.setUrgent(Boolean.TRUE.equals(req.urgent));
        }
        o.setUpdatedAt(LocalDateTime.now());
        Order saved = orderRepository.save(o);

        // 若已生成运单，同步把加急/备注标签推给 logistics-service，
        // 保证运单管理界面能看到最新加急状态。
        if (saved.getExpressNo() != null && !saved.getExpressNo().isBlank()) {
            try {
                TagSyncReq sync = new TagSyncReq();
                sync.setUrgent(saved.getUrgent());
                sync.setRemark(saved.getRemark());
                restTemplate.exchange(
                        logisticsUrl + "/waybills/" + saved.getExpressNo() + "/tags",
                        HttpMethod.PUT,
                        internalEntity(sync),
                        new ParameterizedTypeReference<Result<WaybillResp>>() {
                        });
            } catch (Exception e) {
                // 同步失败只记日志，不影响订单主流程
                log.warn("同步运单标签到 logistics-service 失败：{} -> {}", saved.getOrderNo(), e.getMessage());
            }
        }
        return saved;
    }

    @Data
    public static class TagSyncReq {
        private Boolean urgent;
        private String remark;
    }

    /** 用户可编辑收件信息的订单状态白名单（含 WAYBILL_CREATED：运单刚生成、用户改地址场景）。 */
    private static final java.util.Set<String> USER_EDITABLE_STATUS =
            java.util.Set.of("CREATED", "PAID", "WAYBILL_PENDING", "WAYBILL_CREATED");
    /**
     * 用户可在线取消的订单状态白名单。
     * 包含 WAYBILL_CREATED：当前演示系统中"运单已生成"不等于"快递员已揽件"，
     * 用户此时取消仍合理（订单表标记 CANCELLED、物流端走拦截接口同步）。
     * 真实生产环境在引入"已揽件/在途"状态后，必须把新状态移出本白名单并改走工单流程。
     */
    private static final java.util.Set<String> USER_CANCELLABLE_STATUS =
            java.util.Set.of("CREATED", "PAID", "WAYBILL_PENDING", "WAYBILL_CREATED");

    /**
     * 管理端：部分字段更新（白名单 = status / receiverAddr / note）。
     * 其它字段送进来直接被忽略，避免管理端误改寄件人/价格/运单号等敏感字段。
     *
     * <p>state machine：仅允许 {CREATED, PAID, WAYBILL_CREATED, WAYBILL_PENDING, CANCELLED}
     */
    @Transactional
    public Order adminUpdate(Long id, AdminUpdateReq req) {
        Order o = detail(id);
        if (req.status != null && !req.status.isBlank()) {
            String s = req.status.trim().toUpperCase();
            if (!ALLOWED_STATUS.contains(s)) {
                throw new BizException(ErrorCode.PARAM_INVALID,
                        "非法订单状态：" + req.status + "（允许 " + ALLOWED_STATUS + "）");
            }
            o.setStatus(s);
        }
        if (req.receiverAddr != null) o.setReceiverAddr(req.receiverAddr.trim());
        if (req.note != null)         o.setNote(req.note.trim());
        o.setUpdatedAt(LocalDateTime.now());
        return orderRepository.save(o);
    }

    private static final java.util.Set<String> ALLOWED_STATUS =
            java.util.Set.of("CREATED", "PAID", "WAYBILL_CREATED", "WAYBILL_PENDING", "CANCELLED");

    @Data
    public static class AdminUpdateReq {
        /** 选填。允许的状态见 OrderService.ALLOWED_STATUS */
        public String status;
        /** 选填。完整收货地址（覆盖） */
        public String receiverAddr;
        /** 选填。管理备注（覆盖；空串视为清空） */
        public String note;
    }

    @Data
    public static class UserUpdateReq {
        /** 选填。收件人姓名 */
        public String receiverName;
        /** 选填。收件人电话 */
        public String receiverPhone;
        /** 选填。完整收货地址 */
        public String receiverAddr;
        /** 选填。备注（空串视为清空）。管理端与用户端共用此字段，长度 ≤ 500。 */
        public String note;
    }

    // ---- DTO ----
    @Data
    public static class CreateReq {
        /** 天然幂等键：前端每次提交生成、重试复用；为空则服务端生成。 */
        public String orderNo;
        public String senderName;
        public String senderPhone;
        public String senderAddr;
        public String receiverName;
        public String receiverPhone;
        public String receiverAddr;
        public String goodsDesc;
        public BigDecimal weight;
        /** 选填。下单备注（用户/AI 客服填写，区别于管理备注 note）。长度 ≤ 500。 */
        public String remark;
        /** 选填。是否加急。由下单备注里的紧急关键词自动判定或显式置位。 */
        public Boolean urgent;
    }

    @Data
    public static class RemarkReq {
        /** 目标订单号（AI 客服侧一般按订单号操作）。 */
        public String orderNo;
        /** 选填。覆盖下单备注；空串视为清空。 */
        public String remark;
        /** 选填。true 标记加急，false 取消加急。 */
        public Boolean urgent;
    }

    @Data
    public static class WaybillReq {
        public Long orderId;
        public Long userId;
        public String orderNo;
        public String receiverName;
        public String receiverPhone;
        public String receiverAddr;
        public String goodsDesc;
        public BigDecimal weight;
        public Boolean urgent;
        public String remark;

        public WaybillReq(Long orderId, Long userId, String orderNo, String receiverName, String receiverPhone,
                          String receiverAddr, String goodsDesc, BigDecimal weight, Boolean urgent, String remark) {
            this.orderId = orderId;
            this.userId = userId;
            this.orderNo = orderNo;
            this.receiverName = receiverName;
            this.receiverPhone = receiverPhone;
            this.receiverAddr = receiverAddr;
            this.goodsDesc = goodsDesc;
            this.weight = weight;
            this.urgent = urgent;
            this.remark = remark;
        }
    }

    @Data
    public static class WaybillResp {
        public Long id;
        public String orderNo;
        public String expressNo;
        public String company;
        /** true 表示本次是重复提交，返回的是已有订单（天然幂等）。 */
        public boolean replayed;
    }

    /** create 的返回：订单 + 是否命中幂等复用。 */
    @Data
    public static class CreateResult {
        public Order order;
        public boolean replayed;
    }
}
