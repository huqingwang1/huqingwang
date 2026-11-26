package com.logistics.platform.common;

/**
 * RocketMQ 主题 / Tag 常量（各服务共用，避免拼写不一致）。
 */
public final class RocketMqConstants {

    /** 物流状态变更事件主题 */
    public static final String TOPIC_LOGISTICS_EVENT = "LOGISTICS_EVENT";

    /** 异常件事件（需 AI 生成通知文案） */
    public static final String TAG_EXCEPTION = "EXCEPTION";

    /** 正常状态推进（揽收/运输/派送/签收） */
    public static final String TAG_STATUS = "STATUS";

    /** 订单支付成功事件 */
    public static final String TOPIC_ORDER_PAID = "ORDER_PAID";

    /** 消费者组：通知服务 */
    public static final String GROUP_NOTIFICATION = "NOTIFICATION_CONSUMER";

    /** 消费者组：报表服务 */
    public static final String GROUP_REPORT = "REPORT_CONSUMER";

    private RocketMqConstants() {}
}
