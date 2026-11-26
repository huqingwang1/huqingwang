package com.logistics.order.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 寄件订单。
 */
@Getter
@Setter
@Entity
@Table(name = "t_order")
public class Order {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 订单号 */
    @Column(unique = true, length = 64)
    private String orderNo;

    private Long userId;

    private String senderName;
    private String senderPhone;
    private String senderAddr;

    private String receiverName;
    private String receiverPhone;
    private String receiverAddr;

    private String goodsDesc;
    private BigDecimal weight;   // kg

    private BigDecimal fee;      // 预估运费

    /** 状态：CREATED / PAID / WAYBILL_CREATED / CANCELLED */
    @Column(length = 32)
    private String status = "CREATED";

    /** 关联运单号（由 logistics-service 生成） */
    private String expressNo;

    /** 管理备注（仅 ADMIN 可读写） */
    @Column(length = 500)
    private String note;

    /** 下单备注：用户或 AI 客服下单时填写的备注（区别于管理备注 note）。 */
    @Column(length = 500)
    private String remark;

    /** 是否加急：由下单备注里的紧急关键词（加急/急/尽快…）自动判定，或显式置位。 */
    private Boolean urgent = false;

    private LocalDateTime createdAt = LocalDateTime.now();

    /** 最近一次修改时间（任意字段更新后刷新） */
    private LocalDateTime updatedAt = LocalDateTime.now();
}
