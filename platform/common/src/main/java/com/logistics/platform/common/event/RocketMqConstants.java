package com.logistics.platform.common.event;

/**
 * RocketMQ 主题与标签常量。logistics-service 生产，notification / report 消费。
 */
public final class RocketMqConstants {

    /** 物流状态变更事件主题 */
    public static final String TOPIC_LOGISTICS = "LOGISTICS_EVENT";

    /** 标签：状态变更（含异常） */
    public static final String TAG_STATUS_CHANGE = "STATUS_CHANGE";

    /** 消费者组：通知 */
    public static final String GROUP_NOTIFICATION = "notification-consumer-group";

    /** 消费者组：报表聚合 */
    public static final String GROUP_REPORT = "report-consumer-group";

    private RocketMqConstants() {
    }
}
