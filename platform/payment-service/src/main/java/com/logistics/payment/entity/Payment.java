package com.logistics.payment.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 支付流水。
 */
@Getter
@Setter
@Entity
@Table(name = "t_payment")
public class Payment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /**
     * 商户订单号（关联 order-service 的 orderNo）。
     * ⚠️ 必须 ≥ 64：order-service 的 orderNo 是 UUID 形如
     *    ORD-f5ac9de9-a02f-4a8f-994b-c4646c973da2 = 40 字符，
     *    原来的 length=32 会触发 "Data truncation: Data too long for column 'order_no'"，
     *    进而让 Hibernate 抛 AssertionFailure(null id ...)，表现为支付/退款莫名 500。
     */
    @Column(unique = true, length = 64)
    private String orderNo;

    @Column(length = 64)
    private String expressNo;

    private BigDecimal amount;

    /** 支付通道：MOCK / ALIPAY / WECHAT */
    private String channel = "MOCK";

    /**
     * 状态机：
     *   PENDING          预下单，未支付
     *   PAID已支付
     *   REFUNDING已送达（签收/派送中）时用户提交的退款申请，等待管理员审核
     *   REFUNDED       退款完成
     *
     * 分流规则：快递【未送达】→ 用户可直接自助退款（PAID → REFUNDED）；
     *          快递【已送达】→ 必须管理员审核（PAID → REFUNDING → REFUNDED / PAID）
     */
    @Column(length = 32)
    private String status = "PENDING";

    /** 第三方交易号 */
    private String tradeNo;

    private LocalDateTime createdAt = LocalDateTime.now();
    private LocalDateTime paidAt;

    // ---- 退款申请信息（仅 status = REFUNDING 时有意义）----

    /** 用户填写的退款理由 */
    @Column(length = 500)
    private String refundReason;

    /** 提交退款申请时的运单状态快照（用于审核时判断是否已送达） */
    @Column(length = 32)
    private String waybillStatusAtApply;

    /** 用户提交退款申请的时间 */
    private LocalDateTime refundAppliedAt;

    /** 管理员审核时间 */
    private LocalDateTime refundHandledAt;

    /** 管理员处理人（agent 名） */
    @Column(length = 64)
    private String refundHandler;

    /** 审核备注 / 驳回原因 */
    @Column(length = 500)
    private String refundRemark;

    /** 用户申请退款时的实收金额快照（管理员可部分退款时留档） */
    private BigDecimal refundAmount;
}
