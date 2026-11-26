package com.logistics.notification.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 通知记录：AI 生成的文案 + 推送通道 + 状态。
 */
@Getter
@Setter
@Entity
@Table(name = "t_notification")
public class Notification {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String expressNo;
    private String receiverName;

    /** 关联用户 ID（logistics 发 MQ 时附带）。为空表示系统全局通知（如重发测试）。 */
    private Long userId;

    @Column(length = 2000)
    private String content;        // 完整文案（中文状态 + 地点 + 描述）

    /** 物流状态码（CREATED/COLLECTED/TRANSPORT/DISPATCH/SIGNED/EXCEPTION），供前端渲染彩色徽章 */
    @Column(length = 32)
    private String logisticsStatus;

    /** 中文标题（如「已揽收」「派送中」「运输异常」），供前端直接展示 */
    @Column(length = 64)
    private String title;

    /** 当前所在地点 / 关键地点描述（可为转运中心名） */
    @Column(length = 128)
    private String location;

    /** 通道：IN_APP / SMS / WECHAT */
    private String channel = "IN_APP";

    /**
     * 业务分类：LOGISTICS（物流轨迹）/ PAYMENT（支付）/ REFUND（退款）。
     * 前端据此选徽章配色与图标；为空视为 LOGISTICS（兼容历史数据）。
     */
    @Column(length = 16)
    private String bizType = "LOGISTICS";

    /** 关联订单号（支付/退款类通知用，物流类可为空） */
    @Column(length = 64)
    private String orderNo;

    /**
     * 幂等键（唯一）。同一次业务事件（如同一个订单的 PAID→通知）只允许落一条。
     * 格式：{@code bizType:orderNo:事件键}，为空表示不做幂等（MQ 轨迹类通知）。
     * ⚠️ 必须有：支付/退款接口天然幂等（重复调用返回同一流水），
     *    若不去重，用户会被同一条「已退款」刷屏。
     */
    @Column(unique = true, length = 160)
    private String dedupKey;

    /** 状态：PENDING / SENT / FAILED */
    private String status = "PENDING";

    /** 读取时间（null=未读） */
    private LocalDateTime readAt;

    private LocalDateTime createdAt = LocalDateTime.now();
}
