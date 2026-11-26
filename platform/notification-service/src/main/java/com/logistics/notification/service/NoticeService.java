package com.logistics.notification.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.logistics.notification.entity.Notification;
import com.logistics.notification.repository.NotificationRepository;
import com.logistics.platform.common.event.LogisticsEvent;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.util.Map;

/**
 * 通知服务：调用 AI /notify 生成文案，并写入通知记录（推送通道示意）。
 */
@Service
public class NoticeService {

    @Autowired
    private NotificationRepository notificationRepository;

    @Autowired
    private RestTemplate restTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Value("${notification.ai-service-url:http://127.0.0.1:8000}")
    private String aiServiceUrl;

    /**
     * 处理物流事件 -> 生成并"推送"通知。
     * 全部状态都生成「中文状态 + 地点 + 描述」的完整文案；EXCEPTION 额外走 AI 生成。
     */
    public void handleEvent(LogisticsEvent event) {
        boolean aiWorthy = "EXCEPTION".equals(event.getStatus());   // 异常件才需要 AI 加急文案

        Notification n = new Notification();
        n.setExpressNo(event.getExpressNo());
        n.setReceiverName(event.getUserName());
        n.setUserId(event.getUserId());   // logistics 发事件时附带 → 用户端按 userId 列表/已读
        n.setChannel("IN_APP");

        // 结构化字段：状态码 / 中文标题 / 地点，前端据此渲染徽章
        String status = trimToEmpty(event.getStatus()).toUpperCase();
        n.setLogisticsStatus(status.isEmpty() ? null : status);
        n.setTitle(STATUS_CN.getOrDefault(status, trimToEmpty(event.getStatus())));
        n.setLocation(locationOf(status, hubOf(event.getExpressNo())));

        if (!aiWorthy) {
            n.setContent(buildTraceNotice(event));
            n.setStatus("SENT");
            notificationRepository.save(n);
            return;
        }

        try {
            String notice = callAi(event);
            // AI 文案里的「：」后可能接空（detail 缺失），补上兜底描述避免出现「出现『异常』：。」
            n.setContent(polishAiNotice(notice, event));
            n.setStatus("SENT");   // 演示：站内推送成功
        } catch (Exception e) {
            n.setContent(buildTraceNotice(event));
            n.setStatus("SENT");
        }
        notificationRepository.save(n);
    }

    /** 各状态对应的关键地点描述。 */
    private String locationOf(String status, String hub) {
        return switch (status) {
            case "CREATED" -> "待揽收";
            case "COLLECTED" -> hub + " 转运中心";
            case "TRANSPORT" -> hub + " 转运中心";
            case "DISPATCH" -> hub + " 派送网点";
            case "SIGNED" -> "已送达";
            case "EXCEPTION" -> "运输异常";
            default -> null;
        };
    }

    /** AI 文案兜底修补：detail 为空时补默认异常描述，避免出现「异常：。」这种残句。 */
    private String polishAiNotice(String notice, LogisticsEvent event) {
        String fallback = "包裹出现异常情况";
        String detail = trimToEmpty(event.getDetail());
        if (detail.isEmpty()) {
            detail = EXCEPTION_DESC.getOrDefault(event.getExceptionType(), fallback);
        }
        String text = notice == null ? "" : notice.trim();
        // 出现「：」或「:」紧跟句号/空白 → 说明 detail 位是空的，插进去
        text = text.replaceFirst("：\\s*[。.]", "：" + detail + "。");
        text = text.replaceFirst("([：:])\\s*$", "$1" + detail + "。");
        if (text.isEmpty() || text.equals("通知生成失败")) {
            return buildTraceNotice(event);
        }
        return text;
    }

    private String trimToEmpty(String s) {
        return s == null ? "" : s.trim();
    }

    /** 状态码 → 中文名。 */
    private static final Map<String, String> STATUS_CN = Map.of(
            "CREATED", "已下单",
            "COLLECTED", "已揽收",
            "TRANSPORT", "运输中",
            "DISPATCH", "派送中",
            "SIGNED", "已签收",
            "EXCEPTION", "异常"
    );

    /** 快递公司编码 → 中文名。 */
    private static final Map<String, String> COMPANY_CN = Map.of(
            "SF", "顺丰", "YTO", "圆通", "ZTO", "中通", "YD", "韵达",
            "JD", "京东", "STO", "申通", "EMS", "EMS", "POST", "邮政"
    );

    /** 异常类型 → 中文描述。 */
    private static final Map<String, String> EXCEPTION_DESC = Map.of(
            "DELIVERY_FAILED", "派送未成功，快递员多次联系不上收件人",
            "ADDRESS_WRONG", "收件地址信息有误，无法准确定位",
            "WEATHER_DELAY", "受恶劣天气影响，干线运输延误",
            "LOST", "分拣环节扫描异常，快件疑似遗失",
            "REFUSED", "收件人拒收，包裹正在退回寄件人"
    );

    /** 常见中转城市池（按运单号取模，保证同一运单地点稳定、不同运单有差异）。 */
    private static final String[] HUBS = {
            "深圳", "广州", "上海", "北京", "杭州", "武汉", "成都", "西安",
            "南京", "郑州", "长沙", "青岛", "重庆", "天津", "苏州", "厦门"
    };

    private String hubOf(String expressNo) {
        int h = Math.abs((expressNo == null ? 0 : expressNo.hashCode()));
        return HUBS[h % HUBS.length];
    }

    /**
     * 生成「中文状态 + 地点 + 描述」的轨迹通知文案。
     * 格式：【运输中】顺丰 SF310472716269 已到达 深圳 转运中心，正在发往下一站。
     */
    private String buildTraceNotice(LogisticsEvent event) {
        String status = trimToEmpty(event.getStatus()).toUpperCase();
        String statusCn = STATUS_CN.getOrDefault(status, trimToEmpty(event.getStatus()));
        String companyCode = trimToEmpty(event.getCompany()).toUpperCase();
        String companyCn = COMPANY_CN.getOrDefault(companyCode, companyCode.isEmpty() ? "" : companyCode);
        String no = trimToEmpty(event.getExpressNo());
        String hub = hubOf(no);

        // 事件自带 detail 优先（运营手工填写的说明）
        String detail = trimToEmpty(event.getDetail());

        String body;
        if (!detail.isEmpty()) {
            body = detail;
        } else {
            switch (status) {
                case "CREATED" -> body = "商家已接单，包裹等待快递员揽收。";
                case "COLLECTED" -> body = "快递员已取件，包裹已发往 " + hub + " 转运中心。";
                case "TRANSPORT" -> body = "包裹已到达 " + hub + " 转运中心，正在发往下一站。";
                case "DISPATCH" -> body = "包裹已到达 " + hub + " 派送网点，快递员正在为您派送，请保持电话畅通。";
                case "SIGNED" -> body = "您的包裹已签收，感谢使用。";
                case "EXCEPTION" -> body = EXCEPTION_DESC.getOrDefault(
                        trimToEmpty(event.getExceptionType()).toUpperCase(),
                        "包裹运输异常");
                default -> body = "包裹状态已更新。";
            }
        }

        StringBuilder sb = new StringBuilder();
        sb.append("【").append(statusCn).append("】");
        if (!companyCn.isEmpty()) {
            sb.append(companyCn).append(" ");
        }
        sb.append(no);
        sb.append(" ").append(body);
        return sb.toString();
    }

    /** 调用 Python AI 服务 /notify（字段名与 ai-service 的 NotifyEvent 对齐：snake_case） */
    private String callAi(LogisticsEvent event) throws Exception {
        Map<String, Object> body = Map.of(
                "express_no", event.getExpressNo(),
                "company", event.getCompany() == null ? "" : event.getCompany(),
                "exception_type", event.getExceptionType() == null ? "" : event.getExceptionType(),
                "detail", event.getDetail() == null ? "" : event.getDetail(),
                "user_name", event.getUserName() == null ? "" : event.getUserName()
        );
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        HttpEntity<Map<String, Object>> req = new HttpEntity<>(body, headers);

        ResponseEntity<String> resp = restTemplate.postForEntity(
                aiServiceUrl + "/notify", req, String.class);
        JsonNode root = objectMapper.readTree(resp.getBody());
        return root.path("notice").asText("通知生成失败");
    }

    // ================================================================
    // 支付 / 退款通知（由 payment-service 通过内部接口 POST /notifications/_push 调用）
    // ================================================================

    /**
     * 事件键 → (中文标题, 内容模板)。模板里 {amount}/{orderNo}/{time}/{handler}/{remark} 会被替换。
     *
     * <p>设计要点：通知文案全部由后端按【真实支付流水】字段拼装，
     * 不经过 LLM —— 涉及资金的话术不能有幻觉。</p>
     */
    private static final Map<String, Object[]> PAY_EVENTS = Map.of(
            "PAY_SUCCESS", new Object[]{"支付成功", "money"},
            "REFUND_APPLIED", new Object[]{"退款审核中", "apply"},
            "REFUND_APPROVED", new Object[]{"退款成功", "done"},
            "REFUND_REJECTED", new Object[]{"退款被驳回", "reject"},
            "REFUND_COMPLETED", new Object[]{"退款成功", "done"}
    );

    /** 内容模板：kind 与 PAY_EVENTS 的第二项对应 */
    private static final Map<String, String> PAY_TEMPLATES = Map.of(
            "money", "订单 {orderNo} 支付成功，金额 ¥{amount}，支付流水号 {tradeNo}（{time}）。感谢使用，如需帮助可回复「转人工」。",
            "apply", "订单 {orderNo} 的退款申请已提交，退款金额 ¥{amount}。因快递已进入配送环节，需管理员审核通过后才会原路退回，请耐心等待（{time}）。",
            "done", "订单 {orderNo} 退款已原路退回，金额 ¥{amount}，处理时间 {time}，处理人 {handler}。通常 1-3 个工作日到账，可在「我的订单」查看退款记录。",
            "reject", "很抱歉，订单 {orderNo} 的退款申请未通过审核：{remark}。如仍有疑问，请回复「转人工」联系客服核实。"
    );

    /**
     * 写入一条支付/退款通知。
     *
     * @returntrue=已写入；false=命中幂等键未重复写入
     */
    public boolean pushPaymentNotice(String eventKey, Long userId, String orderNo,
                                     String expressNo, String amount, String tradeNo,
                                     String handler, String remark) {
        Object[] meta = PAY_EVENTS.get(eventKey == null ? "" : eventKey.trim().toUpperCase());
        if (meta == null) {
            return false;
        }
        String bizType = eventKey.toUpperCase().startsWith("PAY") ? "PAYMENT" : "REFUND";
        String kind = (String) meta[1];

        // 幂等：同一订单的同一事件只落一条。支付/退款接口本身幂等（重复调用返回同一流水），
        // 若这里不去重，用户会被同一条「已退款」刷屏。
        String dedupKey = bizType + ":" + orderNo + ":" + eventKey.toUpperCase();
        if (notificationRepository.existsByDedupKey(dedupKey)) {
            return false;
        }

        String time = java.time.LocalDateTime.now()
                .withNano(0).toString().replace('T', ' ');
        String content = PAY_TEMPLATES.get(kind) == null ? kind
                : PAY_TEMPLATES.get(kind)
                .replace("{orderNo}", nullToDash(orderNo))
                .replace("{amount}", nullToDash(amount))
                .replace("{tradeNo}", nullToDash(tradeNo))
                .replace("{time}", time)
                .replace("{handler}", nullToDash(handler))
                .replace("{remark}", nullToDash(remark));

        Notification n = new Notification();
        n.setUserId(userId);
        n.setOrderNo(orderNo);
        n.setExpressNo(expressNo);
        n.setChannel("IN_APP");
        n.setBizType(bizType);
        n.setDedupKey(dedupKey);
        n.setTitle((String) meta[0]);
        n.setLogisticsStatus(bizType);          // 前端按此选徽章：PAYMENT / REFUND
        n.setLocation("订单 " + nullToDash(orderNo));
        n.setContent(content);
        n.setStatus("SENT");
        try {
            notificationRepository.save(n);
        } catch (org.springframework.dao.DataIntegrityViolationException e) {
            // 并发下唯一键冲突 = 另一请求已写入，同样视为「无需重复通知」
            return false;
        }
        return true;
    }

    private static String nullToDash(String s) {
        return (s == null || s.isBlank()) ? "-" : s;
    }
}
