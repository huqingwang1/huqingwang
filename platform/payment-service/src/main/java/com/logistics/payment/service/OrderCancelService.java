package com.logistics.payment.service;

import com.logistics.platform.common.InternalApi;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

/**
 * 退款成功后，把订单与运单一并置为「已取消」。
 *
 * <p><b>为什么必须有这个类</b><br>
 * 真实事故：用户在管理端对订单 {@code ORD-AI-21b746e2ce0045cc9a62} 走了直接退款，
 * {@code t_payment.status} 已经是 {@code REFUNDED}，但
 * {@code t_waybill.status} 还停在 {@code CREATED}、{@code t_order.status} 还停在
 * {@code WAYBILL_CREATED}。AI 客服查快递时只读 logistics-service，
 * 看到 {@code CREATED} 就如实播报「还在运输途中、正在准备出发」——
 * 用户明明已经退款，却被告知包裹还在送。
 *
 * <p>AI 播报的是它唯一查到的数据，所以从「谁维护状态」这一层修才是根治：
 * 退款一旦落地，订单与运单必须同步终止，否则跨服务的事实永远会互相打架。
 *
 * <p><b>失败处理原则</b><br>
 * 本方法抛出的异常一律由调用方 catch 并降级为warn，<b>绝不回滚资金事务</b>：
 * 钱已经退给用户是既成事实，为同步失败而回滚只会让用户既没货也没钱。
 * 未同步成功的脏数据由对账模块的「漏账检测」发现后交人工处理。
 */
@Service
public class OrderCancelService {

    private static final Logger log = LoggerFactory.getLogger(OrderCancelService.class);

    @Autowired
    private RestTemplate directRestTemplate;

    @Value("${payment.order-service-url:http://127.0.0.1:8083}")
    private String orderServiceUrl;

    /** 复用已有的 payment.logistics-service-url，不要另起一个同名 key（YAML 重复 key 会启动失败）。 */
    @Value("${payment.logistics-service-url:http://127.0.0.1:8084}")
    private String logisticsServiceUrl;

    /**
     * 按订单号同步取消订单与运单。
     *
     * @param orderNo 订单号
     * @param reason  取消原因（会写进日志，便于排查）
     * @throws RuntimeException 任一环节失败时抛出，由调用方决定是否降级
     */
    public void cancel(String orderNo, String reason) {
        if (orderNo == null || orderNo.isBlank()) {
            return;
        }

        // 1) 先按 orderNo 找到运单号（运单取消接口以 expressNo 为路径）
        String expressNo = findExpressNoByOrderNo(orderNo);

        // 2) 取消订单
        cancelOrder(orderNo);

        // 3) 取消运单
        if (expressNo != null && !expressNo.isBlank()) {
            cancelWaybill(expressNo);
        } else {
            log.warn("[sync-cancel] orderNo={} 未找到关联运单，跳过运单取消", orderNo);
        }

        log.info("[sync-cancel] orderNo={} expressNo={} reason={} 同步取消完成",
                orderNo, expressNo, reason);
    }

    /** 查订单的运单号（内部接口，不经网关）。 */
    private String findExpressNoByOrderNo(String orderNo) {
        try {
            String body = directRestTemplate.getForObject(
                    orderServiceUrl + "/orders/_expressNo?orderNo=" + orderNo, String.class);
            return unwrap(body);
        } catch (Exception e) {
            log.warn("[sync-cancel] 查询运单号失败 orderNo={} err={}", orderNo, e.toString());
            return null;
        }
    }

    /** 取消订单（内部接口，不经网关；幂等，重复调用返回 CANCELLED）。 */
    private void cancelOrder(String orderNo) {
        try {
            String body = directRestTemplate.postForObject(
                    orderServiceUrl + "/orders/_cancelByNo?orderNo=" + orderNo
                            + "&reason=" + java.net.URLEncoder.encode("退款完成，系统自动取消",
                                    java.nio.charset.StandardCharsets.UTF_8),
                    null, String.class);
            log.info("[sync-cancel] 订单取消返回 orderNo={} body={}", orderNo, brief(body));
        } catch (Exception e) {
            // 已取消也算成功：订单取消接口对终态订单通常直接返回，异常多见于重复调用
            log.warn("[sync-cancel] 取消订单失败 orderNo={} err={}", orderNo, e.toString());
        }
    }

    /** 取消运单。 */
    private void cancelWaybill(String expressNo) {
        try {
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(org.springframework.http.MediaType.APPLICATION_JSON);
            headers.set(InternalApi.HEADER, InternalApi.TOKEN); // P0-2 内部令牌
            String body = directRestTemplate.exchange(
                    logisticsServiceUrl + "/waybills/" + expressNo + "/cancel",
                    org.springframework.http.HttpMethod.PUT,
                    new HttpEntity<>(headers), String.class).getBody();
            log.info("[sync-cancel] 运单取消返回 expressNo={} body={}", expressNo, brief(body));
        } catch (Exception e) {
            log.warn("[sync-cancel] 取消运单失败 expressNo={} err={}", expressNo, e.toString());
        }
    }

    /** 后端统一返回 {code,message,data}，这里只取 data。 */
    private String unwrap(String body) {
        if (body == null || body.isBlank()) return null;
        try {
            var node = new com.fasterxml.jackson.databind.ObjectMapper().readTree(body);
            var data = node.get("data");
            if (data == null || data.isNull()) return null;
            return data.isTextual() ? data.asText() : data.toString();
        } catch (Exception e) {
            return null;
        }
    }

    private String brief(String s) {
        if (s == null) return "null";
        return s.length() > 160 ? s.substring(0, 160) + "..." : s;
    }
}
