package com.logistics.payment.service;

import com.logistics.platform.common.BizException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;

import java.util.Map;

/**
 * 订单状态查询（供漏账检测使用）。
 *
 * <p>为什么 payment-service 要反查 order-service：
 * 「订单已取消但钱没退」这类漏账，光看 payment 自己的状态机查不出来 ——
 * payment 只有被调用 refund() 才会离开 PAID。
 * 必须交叉校验 order 的真实状态，才能发现「订单已 CANCELLED 但支付仍 PAID」的脏数据。
 *
 * <p>服务地址写死 127.0.0.1：本项目 Java 服务由 svc.sh 以独立进程运行，
 * 不是 Docker 容器网络，不能用 http://order-service 这种服务名。
 * 直连会绕过 Gateway，所以自己带 X-User-Id 头。</p>
 */
@Service
public class OrderStatusService {

    private static final Logger log = LoggerFactory.getLogger(OrderStatusService.class);

    private final RestTemplate restTemplate;

    @Value("${payment.order-service-url:http://127.0.0.1:8083}")
    private String orderServiceUrl;

    public OrderStatusService(RestTemplate restTemplate) {
        this.restTemplate = restTemplate;
    }

    /** 内部调用无需特殊角色头：/orders/_status 是内网专用接口，不走 @AdminOnly 鉴权 */
    private static final java.util.Map<String, String> INTERNAL_HEADERS = java.util.Map.of(
            "X-User-Id", "0"
    );

    /**
     * 按订单号查订单状态。
     *
     * <p>走内网接口 {@code GET /orders/_status}（与 /orders/_count 同一约定）：
     * 不能用 {@code GET /orders/admin}，那个接口标了 {@code @AdminOnly}，
     * 鉴权靠网关自验签 JWT 角色头，内部服务伪造不了，只会拿到 403。
     * 也不能用 {@code GET /orders}，那个只返回某个 X-User-Id 本人的订单，覆盖不到全量漏账。</p>
     *
     * @return 订单状态（如 WAYBILL_CREATED / CANCELLED）；查不到时返回 UNKNOWN
     */
    public String statusByOrderNo(String orderNo) {
        if (orderNo == null || orderNo.isBlank()) return "UNKNOWN";
        try {
            String url = orderServiceUrl + "/orders/_status?orderNo=" + orderNo;
            Object body = getInternal(url);
            if (body instanceof Map<?, ?> m) {
                Object data = m.get("data");
                if (data != null && !String.valueOf(data).isBlank()) {
                    return String.valueOf(data);
                }
            }
            return "UNKNOWN";
        } catch (Exception e) {
            // 反查失败不能阻断对账：返回 UNKNOWN，由调用方按需决定是否计入差异
            log.warn("[leak-audit] 查询订单状态失败 orderNo={} err={}", orderNo, e.toString());
            return "UNKNOWN";
        }
    }

    /**
     * 按订单号查【订单归属用户 id】。
     *
     * <p>用于支付/退款站内通知：t_notification 按 userId 过滤，
     * 而 t_payment 表本身不存 userId，必须反查订单才知道这条通知该发给谁。</p>
     *
     * @return 归属用户 id；订单不存在或反查失败返回 0（调用方据此跳过发通知）
     */
    public long ownerByOrderNo(String orderNo) {
        if (orderNo == null || orderNo.isBlank()) return 0L;
        try {
            String url = orderServiceUrl + "/orders/_owner?orderNo=" + orderNo;
            Object body = getInternal(url);
            if (body instanceof Map<?, ?> m) {
                Object data = m.get("data");
                if (data != null) {
                    return Long.parseLong(String.valueOf(data));
                }
            }
            return 0L;
        } catch (Exception e) {
            log.warn("[notify] 查询订单归属失败 orderNo={} err={}", orderNo, e.toString());
            return 0L;
        }
    }

    /**
     * 内部接口调用：把 INTERNAL_HEADERS 作为真正的 HTTP 头发出去。
     * 不能用 {@code getForObject(url, Class, map)} —— 第三参是 URI 变量而非请求头，
     * 会导致 X-User-Id 头从未真正发出（P2-3 修复点）。
     */
    private Object getInternal(String url) {
        HttpHeaders headers = new HttpHeaders();
        headers.setAll(INTERNAL_HEADERS);
        return restTemplate.exchange(url, HttpMethod.GET, new HttpEntity<>(headers), Object.class).getBody();
    }
}
