package com.logistics.payment.service;

import com.logistics.payment.entity.Payment;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;
import java.util.Map;

/**
 * 支付 / 退款站内通知推送（写入 notification-service）。
 *
 * <p>为什么需要：用户在管理端点了退款、或支付成功，用户本人并不一定马上知道。
 * 「我的订单」页是用户唯一能看到退款结果的地方，而AI 客服是用户最常用的查询入口。
 * 所以支付状态变化必须主动写一条站内通知，让用户端「通知中心」能看到。</p>
 *
 * <p>三条工程约束：</p>
 * <ol>
 *   <li><b>通知失败不能影响资金流程</b>：这里全部try-catch 吞掉异常，只打warn。
 *       钱退没退是支付服务的职责，通知只是附带的副作用，绝不能因为通知服务挂了导致退款回滚。</li>
 *   <li><b>必须发在事务提交之后</b>：@Transactional 方法里直接发通知，
 *       若之后事务回滚，用户就会收到一条「已退款」的假通知。所以统一在
 *       {@link PaymentService} 的事务方法<b>返回之后</b>由调用方触发，
 *       或用 TransactionSynchronization 挂 afterCommit。</li>
 *   <li><b>幂等</b>：由 notification-service 的 dedupKey
 *       （bizType:orderNo:eventKey）保证，同一事件重复调用只落一条。</li>
 * </ol>
 */
@Service
public class PaymentNoticeService {

    private static final Logger log = LoggerFactory.getLogger(PaymentNoticeService.class);

    private final RestTemplate restTemplate;
    private final OrderStatusService orderStatusService;

    @Value("${payment.notification-service-url:http://127.0.0.1:8085}")
    private String notificationServiceUrl;

    @Value("${notification.internal-token:logistics-notify-internal-2026}")
    private String internalToken;

    public PaymentNoticeService(RestTemplate restTemplate, OrderStatusService orderStatusService) {
        this.restTemplate = restTemplate;
        this.orderStatusService = orderStatusService;
    }

    /** 支付成功 */
    public void notifyPaid(Payment p) {
        push("PAY_SUCCESS", p, null, null);
    }

    /** 用户提交退款申请，进入审核队列 */
    public void notifyRefundApplied(Payment p) {
        push("REFUND_APPLIED", p, null, null);
    }

    /** 管理员审核通过（退款完成） */
    public void notifyRefundApproved(Payment p, String remark) {
        push("REFUND_APPROVED", p, p == null ? null : p.getRefundHandler(), remark);
    }

    /** 管理员审核驳回（退款未通过） */
    public void notifyRefundRejected(Payment p, String remark) {
        push("REFUND_REJECTED", p, p == null ? null : p.getRefundHandler(), remark);
    }

    /** 管理端/漏账补退直接退款完成 */
    public void notifyRefundCompleted(Payment p, String remark) {
        push("REFUND_COMPLETED", p, p == null ? null : p.getRefundHandler(), remark);
    }

    /**
     * 统一推送入口。
     *
     * @param eventKey PAY_SUCCESS / REFUND_APPLIED / REFUND_APPROVED / REFUND_REJECTED / REFUND_COMPLETED
     * @param p真实支付流水（金额/运单号/流水号都从这里取，绝不用调用方拼的字符串）
     * @param handler 处理人（管理员审核类事件才有）
     * @param remark  备注 / 驳回原因
     */
    private void push(String eventKey, Payment p, String handler, String remark) {
        try {
            if (p == null || p.getOrderNo() == null || p.getOrderNo().isBlank()) {
                return;
            }
            // 通知按 userId 投递，而支付流水本身不存 userId，必须反查订单归属
            long userId = orderStatusService.ownerByOrderNo(p.getOrderNo());
            if (userId <= 0) {
                log.warn("[notify] 找不到订单归属用户，跳过通知 orderNo={} event={}",
                        p.getOrderNo(), eventKey);
                return;
            }
            BigDecimal amt = p.getRefundAmount() != null ? p.getRefundAmount() : p.getAmount();

            MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
            form.add("eventKey", eventKey);
            form.add("userId", String.valueOf(userId));
            form.add("orderNo", p.getOrderNo());
            form.add("expressNo", nvl(p.getExpressNo()));
            form.add("amount", amt == null ? "" : amt.toPlainString());
            form.add("tradeNo", nvl(p.getTradeNo()));
            form.add("handler", nvl(handler));
            form.add("remark", nvl(remark));

            HttpHeaders headers = new HttpHeaders();
            //内部令牌：网关已拦掉 /_ 开头路径，这里是直连 8085，仍带令牌做二次防线
            headers.set("X-Internal-Token", internalToken);

            HttpEntity<MultiValueMap<String, String>> req = new HttpEntity<>(form, headers);
            restTemplate.postForEntity(notificationServiceUrl + "/notifications/_push",
                    req, Map.class);
            log.info("[notify] 已推送通知 event={} orderNo={} userId={}", eventKey, p.getOrderNo(), userId);
        } catch (Exception e) {
            // 铁律：通知失败绝不能影响资金流程，只记录日志
            log.warn("[notify] 推送通知失败 event={} err={}", eventKey, e.toString());
        }
    }

    private static String nvl(String s) {
        return s == null ? "" : s;
    }
}