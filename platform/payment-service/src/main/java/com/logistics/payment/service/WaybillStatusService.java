package com.logistics.payment.service;

import com.logistics.platform.common.BizException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.util.Map;

/**
 * 运单状态查询（供退款审核分流使用）。
 *
 * <p>为什么放在 payment-service 里自己调 logistics-service：
 * 直连 logistics-service 会绕过 Gateway，所以必须自己带X-User-Id头；
 * 退款审核只需要读状态，不涉及用户身份，这里用系统内部标识即可。</p>
 *
 * <p>服务地址写死 127.0.0.1：本项目 Java 服务由 svc.sh 以独立进程运行，
 * 不是 Docker 容器网络，不能用 http://logistics-service 这种服务名。</p>
 */
@Service
public class WaybillStatusService {

    private static final Logger log = LoggerFactory.getLogger(WaybillStatusService.class);

    /**
     * 需要管理员审核的运单状态：已揽收 / 运输中 / 派送中 / 签收 / 异常件 / 未知。
     * 只要快递离开仓库进入实际配送环节，一律转人工 —— 从严不从前。
     * 唯一可自助退款的「未送达」状态是 CREATED（已下单，尚未揽收）。
     */
    private static final java.util.Set<String> SELF_REFUND_STATUSES =
            java.util.Set.of("CREATED");

    private final RestTemplate restTemplate;

    @Value("${payment.logistics-service-url:http://127.0.0.1:8084}")
    private String logisticsServiceUrl;

    public WaybillStatusService(RestTemplate restTemplate) {
        this.restTemplate = restTemplate;
    }

    /** 内部调用 logistics-service 的请求实体：携带 X-Internal-Token 令牌。 */
    private org.springframework.http.HttpEntity<Void> internalEntity() {
        org.springframework.http.HttpHeaders h = new org.springframework.http.HttpHeaders();
        h.set(com.logistics.platform.common.InternalApi.HEADER,
                com.logistics.platform.common.InternalApi.TOKEN);
        return new org.springframework.http.HttpEntity<>(h);
    }

    /**
     * 按订单号查运单状态。
     *
     * @return 运单状态（如 TRANSPORT / SIGNED）；查不到时返回 UNKNOWN
     */
    public String statusByOrderNo(String orderNo) {
        if (orderNo == null || orderNo.isBlank()) return "UNKNOWN";
        try {
            String url = logisticsServiceUrl + "/waybills/order/" + orderNo;
            // GET /waybills/order/** 已加内部令牌校验：payment-service 直连 logistics
            // （不过网关），必须主动带 X-Internal-Token，否则会被 403 拒绝、
            // 状态恒为 UNKNOWN，导致所有退款都被误判为「需人工审核」。
            java.util.Map<?, ?> body = restTemplate.exchange(
                    url, org.springframework.http.HttpMethod.GET,
                    internalEntity(), Map.class).getBody();
            if (body == null) return "UNKNOWN";
            // logistics 返回 {code,message,data}，真正状态在 data.status
            Object data = body.get("data");
            if (data instanceof Map<?, ?> m) {
                Object st = m.get("status");
                if (st != null && !String.valueOf(st).isBlank()) {
                    return String.valueOf(st);
                }
            }
            // 兜底：某些部署可能直接返回运单对象
            Object st = body.get("status");
            if (st != null && !String.valueOf(st).isBlank()) return String.valueOf(st);
            return "UNKNOWN";
        } catch (Exception e) {
            // 查不到状态不能阻断退款流程：保守起见按「已送达」处理，要求管理员审核
            log.warn("[refund] 查询运单状态失败 orderNo={} err={}，按需人工审核处理", orderNo, e.toString());
            return "UNKNOWN";
        }
    }

    /**
     * 是否需要管理员审核。
     * 只有 CREATED（已下单未揽收）返回 false 可自助退款；
     * UNKNOWN 保守返回 true（查不到状态不误放行退款）。
     */
    public boolean isDelivered(String waybillStatus) {
        if (waybillStatus == null || waybillStatus.isBlank()) return true;
        return !SELF_REFUND_STATUSES.contains(waybillStatus.trim().toUpperCase());
    }

    /**
     * 退款分流判定（比 isDelivered 多考虑了 CANCELLED）。
     *
     * <p>为什么需要单独判 CANCELLED：订单取消时 logistics-service 会把运单置为 CANCELLED，
     * 此时如果退款再实时查状态，会看到 CANCELLED 而误判成「已揽收→需审核」，
     * 导致本来未揽收、用户自助取消的单退不了钱。
     * 所以约定：<b>CANCELLED 一律视为「未揽收」可自助退款</b> ——
     * 既然已取消，包裹必然没有继续配送，谈不上薅羊毛风险。
     * 调用方应优先传取消前的快照以获得最准确的判定。</p>
     */
    public boolean needAudit(String waybillStatus) {
        if (waybillStatus == null || waybillStatus.isBlank()) return true;
        String s = waybillStatus.trim().toUpperCase();
        if ("CANCELLED".equals(s)) return false;
        return isDelivered(s);
    }

    /** 面向用户的状态文案（说明为什么需要审核） */
    public String deliveredHint(String waybillStatus) {
        if (waybillStatus == null || waybillStatus.isBlank()) {
            return "快递已进入配送环节，退款需管理员审核通过后原路退回";
        }
        String cn = toCn(waybillStatus);
        if ("CREATED".equalsIgnoreCase(waybillStatus.trim())
                || "CANCELLED".equalsIgnoreCase(waybillStatus.trim())) {
            return "快递尚未揽收，可直接申请退款";
        }
        return "快递已" + cn + "，退款需管理员审核通过后原路退回";
    }

    private String toCn(String s) {
        if (s == null) return "进入配送";
        return switch (s.trim().toUpperCase()) {
            case "CREATED" -> "下单（未揽收）";
            case "COLLECTED" -> "揽收";
            case "TRANSPORT" -> "运输中";
            case "DISPATCH" -> "派送中";
            case "SIGNED" -> "签收";
            case "EXCEPTION" -> "异常处理";
            case "CANCELLED" -> "取消（未揽收）";
            case "UNKNOWN" -> "进入配送环节（状态未知）";
            default -> "进入配送环节（" + s + "）";
        };
    }
}