package com.logistics.platform.common.event;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 物流状态变更事件：logistics-service 发出，notification / report 消费。
 * 与 AI 服务 /notify 接口入参保持一致（见 ai-service/app/main.py NotifyEvent）。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LogisticsEvent implements Serializable {

    /** 运单号 */
    private String expressNo;

    /** 快递公司编码，如 SF / YTO */
    private String company;

    /** 关联订单号 */
    private String orderNo;

    /** 当前物流状态：COLLECTED / TRANSPORT / DISPATCH / SIGNED / EXCEPTION */
    private String status;

    /** 异常类型（状态为 EXCEPTION 时有效）：见 ai-service 的 EXCEPTION_TYPE_MAP */
    private String exceptionType;

    /** 变更说明 / 异常详情 */
    private String detail;

    /** 收件人姓名（用于生成通知文案） */
    private String userName;

    /** 关联用户 ID（用于通知中心按 userId 过滤） */
    private Long userId;

    /** 事件时间 */
    private LocalDateTime occurredAt;

    /** 是否为模拟器生成的演示数据（仅演示用，便于区分真实异常与压测/测试数据）。
     *  真实事件为 null/false；模拟器注入为 true。 */
    private Boolean simulated;
}
