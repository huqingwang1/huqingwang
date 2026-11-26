package com.logistics.logistics.service;

import com.logistics.logistics.entity.Waybill;
import com.logistics.logistics.repository.WaybillRepository;
import com.logistics.platform.common.BizException;
import com.logistics.platform.common.PageResult;
import com.logistics.platform.common.event.LogisticsEvent;
import com.logistics.platform.common.event.RocketMqConstants;
import lombok.Data;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * 运单业务：生成运单、对接快递、状态变更时发 MQ 事件（供 notification/report 消费）。
 */
@Service
public class LogisticsService {

    @Autowired
    private WaybillRepository waybillRepository;

    @Autowired
    private RocketMQTemplate rocketMQTemplate;

    @Value("${logistics.default-company:SF}")
    private String defaultCompany;

    @Transactional
    public Waybill create(CreateWaybillReq req) {
        Waybill w = new Waybill();
        w.setExpressNo(generateExpressNo(defaultCompany));
        w.setCompany(defaultCompany);
        w.setOrderId(req.orderId);
        w.setOrderNo(req.orderNo);
        w.setUserId(req.userId);
        w.setReceiverName(req.receiverName);
        w.setReceiverPhone(req.receiverPhone);
        w.setReceiverAddr(req.receiverAddr);
        w.setGoodsDesc(req.goodsDesc);
        w.setWeight(req.weight);
        w.setStatus("CREATED");
        w.setUrgent(Boolean.TRUE.equals(req.urgent));
        w.setRemark(req.remark);
        Waybill saved = waybillRepository.save(w);

        // 发 MQ 事件：运单已创建
        sendEvent(saved, "CREATED", null, "运单已创建");
        return saved;
    }

    /** 推进物流状态（演示用：模拟揽收/运输/派送/签收，或异常） */
    @Transactional
    public Waybill changeStatus(String expressNo, String newStatus, String exceptionType, String detail) {
        Waybill w = waybillRepository.findByExpressNo(expressNo)
                .orElseThrow(() -> new BizException("运单不存在"));
        w.setStatus(newStatus);
        Waybill saved = waybillRepository.save(w);
        sendEvent(saved, newStatus, exceptionType, detail);
        return saved;
    }

    /**
     * 取消运单：由 order-service 在订单取消后同步调用，
     * 避免订单已取消但运单状态仍显示"已下单"。
     */
    @Transactional
    public Waybill cancel(String expressNo) {
        Waybill w = waybillRepository.findByExpressNo(expressNo)
                .orElseThrow(() -> new BizException("运单不存在"));
        w.setStatus("CANCELLED");
        Waybill saved = waybillRepository.save(w);
        sendEvent(saved, "CANCELLED", null, "运单已取消");
        return saved;
    }

    /** 更新运单的加急/备注标签（由 order-service 在用户修改订单备注/加急后同步调用）。 */
    @Transactional
    public Waybill updateTags(String expressNo, Boolean urgent, String remark) {
        Waybill w = waybillRepository.findByExpressNo(expressNo)
                .orElseThrow(() -> new BizException("运单不存在"));
        if (urgent != null) {
            w.setUrgent(urgent);
        }
        if (remark != null) {
            w.setRemark(remark.trim());
        }
        return waybillRepository.save(w);
    }

    public Waybill query(String expressNo) {
        return waybillRepository.findByExpressNo(expressNo)
                .orElseThrow(() -> new BizException("运单不存在"));
    }

    /**
     * 按订单号查运单（退款审核分流用）。
     * 用户端手里只有 orderNo（快递生成前），退款要判断"是否已送达"必须支持按订单号反查。
     * 查不到返回 null（不抛异常）—— 订单刚下单、运单还没生成时属正常情况。
     */
    public Waybill queryByOrderNo(String orderNo) {
        if (orderNo == null || orderNo.isBlank()) return null;
        return waybillRepository.findByOrderNo(orderNo).orElse(null);
    }

    /** 用户端轨迹查询：按运单状态构造模拟轨迹时间线。 */
    public TrackResult track(String expressNo) {
        Waybill w = query(expressNo);
        String code = w.getCompany() == null ? "SF" : w.getCompany().toUpperCase();
        String cnCompany = COMPANY_NAMES.getOrDefault(code, code);
        String cnStatus = STATUS_NAMES.getOrDefault(w.getStatus(), w.getStatus());

        LocalDateTime base = w.getCreatedAt() == null ? LocalDateTime.now() : w.getCreatedAt();
        DateTimeFormatter fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
        List<TrackResult.TraceNode> traces = buildTraces(w.getStatus(), base, fmt);

        TrackResult r = new TrackResult();
        r.setExpressNo(w.getExpressNo());
        r.setCompany(cnCompany);
        r.setCompanyCode(code);
        r.setStatus(cnStatus);
        r.setEta("SIGNED".equals(w.getStatus()) ? "已送达" : base.plusDays(3).format(fmt));
        r.setTraces(traces);
        return r;
    }

    private static final Map<String, String> COMPANY_NAMES = Map.of(
            "SF", "顺丰",
            "YTO", "圆通",
            "ZTO", "中通",
            "YD", "韵达",
            "JD", "京东",
            "STO", "申通",
            "EMS", "EMS",
            "POST", "邮政"
    );

    private static final Map<String, String> STATUS_NAMES = Map.of(
            "CREATED", "已下单",
            "COLLECTED", "已揽收",
            "TRANSPORT", "运输中",
            "DISPATCH", "派送中",
            "SIGNED", "已签收",
            "EXCEPTION", "异常",
            "CANCELLED", "已取消"
    );

    private List<TrackResult.TraceNode> buildTraces(String status, LocalDateTime base, DateTimeFormatter fmt) {
        String s = status == null ? "CREATED" : status.toUpperCase();
        List<TrackResult.TraceNode> list = new ArrayList<>();
        // 已取消：仅显示取消节点，不再显示在途节点
        if ("CANCELLED".equals(s)) {
            list.add(node(base, fmt, "【已取消】订单已取消，包裹不再发出"));
            return list;
        }
        // 从当前状态往回构造节点，保证时间线从上到下为「最新 → 最旧」
        if ("SIGNED".equals(s) || "DISPATCH".equals(s) || "TRANSPORT".equals(s) || "COLLECTED".equals(s) || "CREATED".equals(s)) {
            list.add(node(base, fmt, "【下单成功】商家已接单，包裹等待揽收"));
        }
        if ("SIGNED".equals(s) || "DISPATCH".equals(s) || "TRANSPORT".equals(s) || "COLLECTED".equals(s)) {
            list.add(node(base.plusHours(2), fmt, "【已揽收】快递员已取件，快件准备发往转运中心"));
        }
        if ("SIGNED".equals(s) || "DISPATCH".equals(s) || "TRANSPORT".equals(s)) {
            list.add(node(base.plusHours(14), fmt, "【运输中】快件到达深圳转运中心，正发往下一站"));
            list.add(node(base.plusHours(18), fmt, "【运输中】快件离开深圳转运中心，发往目的地分拨中心"));
        }
        if ("SIGNED".equals(s) || "DISPATCH".equals(s)) {
            list.add(node(base.plusDays(2).plusHours(6), fmt, "【派送中】快件已到达站点，快递员正在为您派送"));
        }
        if ("SIGNED".equals(s)) {
            list.add(node(base.plusDays(3), fmt, "【已签收】您的快件已签收，感谢使用"));
        }
        if ("EXCEPTION".equals(s)) {
            list.add(node(base, fmt, "【异常提醒】包裹运输异常，建议联系客服处理"));
            list.add(node(base.plusHours(2), fmt, "【已下单】商家已接单，包裹等待揽收"));
        }
        return list;
    }

    private TrackResult.TraceNode node(LocalDateTime t, DateTimeFormatter fmt, String desc) {
        TrackResult.TraceNode n = new TrackResult.TraceNode();
        n.setTime(t.format(fmt));
        n.setDesc(desc);
        return n;
    }

    public List<Waybill> all() {
        return waybillRepository.findAll();
    }

    /** 运单列表分页（按创建时间倒序）。page/size 均为 1 基。 */
    public PageResult<Waybill> page(int page, int size) {
        int p = Math.max(1, page);
        int s = Math.min(100, Math.max(1, size));
        org.springframework.data.domain.Page<Waybill> pg = waybillRepository.findAll(
                org.springframework.data.domain.PageRequest.of(p - 1, s,
                        org.springframework.data.domain.Sort.by(
                                org.springframework.data.domain.Sort.Direction.DESC, "createdAt")));
        return PageResult.fromPage(pg.getTotalElements(), pg.getContent(), p, s);
    }

    /** 发物流状态变更事件到 RocketMQ（中间件不可用时降级，仅记录） */
    private void sendEvent(Waybill w, String status, String exceptionType, String detail) {
        try {
            LogisticsEvent event = LogisticsEvent.builder()
                    .expressNo(w.getExpressNo())
                    .company(w.getCompany())
                    .orderNo(w.getOrderNo())
                    .status(status)
                    .exceptionType(exceptionType)
                    .detail(detail)
                    .userName(w.getReceiverName())
                    .userId(w.getUserId())
                    .occurredAt(LocalDateTime.now())
                    .build();
            rocketMQTemplate.convertAndSend(RocketMqConstants.TOPIC_LOGISTICS, event);
        } catch (Exception e) {
            // MQ 不可用不影响主流程
        }
    }

    private String generateExpressNo(String company) {
        Random r = new Random();
        StringBuilder sb = new StringBuilder(company);
        for (int i = 0; i < 12; i++) sb.append(r.nextInt(10));
        return sb.toString();
    }

    @Data
    public static class CreateWaybillReq {
        public Long orderId;
        public Long userId;
        public String orderNo;
        public String receiverName;
        public String receiverPhone;
        public String receiverAddr;
        public String goodsDesc;
        public java.math.BigDecimal weight;
        /** 从订单透传的加急标记。 */
        public Boolean urgent;
        /** 从订单透传的下单备注。 */
        public String remark;
    }

    /** 用户端轨迹查询结果（兼容原 express-service 返回结构）。 */
    @Data
    public static class TrackResult {
        private String expressNo;
        private String company;
        private String companyCode;
        private String status;
        private String eta;
        private List<TraceNode> traces;

        @Data
        public static class TraceNode {
            private String time;
            private String desc;
        }
    }
}
