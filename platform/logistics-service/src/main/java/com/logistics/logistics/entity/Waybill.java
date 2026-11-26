package com.logistics.logistics.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 运单：关联订单，记录快递公司与单号、当前状态。
 */
@Getter
@Setter
@Entity
@Table(name = "t_waybill")
public class Waybill {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 运单号（真实应来自快递100/顺丰开放平台下单返回，演示用本地生成） */
    @Column(unique = true, length = 32)
    private String expressNo;

    /** 快递公司编码：SF / YTO / ZTO ... */
    private String company;

    private Long orderId;
    private String orderNo;

    /** 关联用户 ID（用于通知中心按 userId 过滤） */
    private Long userId;

    private String receiverName;
    private String receiverPhone;
    private String receiverAddr;

    private String goodsDesc;
    private java.math.BigDecimal weight;

    /** 状态：CREATED / COLLECTED / TRANSPORT / DISPATCH / SIGNED / EXCEPTION */
    @Column(length = 32)
    private String status = "CREATED";

    /** 是否加急：从订单透传，方便运单管理界面直接展示。 */
    private Boolean urgent = false;

    /** 下单备注：从订单透传，方便运单管理界面查看。 */
    @Column(length = 500)
    private String remark;

    private LocalDateTime createdAt = LocalDateTime.now();
}
