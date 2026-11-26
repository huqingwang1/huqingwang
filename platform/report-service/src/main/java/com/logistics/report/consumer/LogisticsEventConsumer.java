package com.logistics.report.consumer;

import com.logistics.platform.common.event.LogisticsEvent;
import com.logistics.platform.common.event.RocketMqConstants;
import com.logistics.report.service.ReportService;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.core.RocketMQListener;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 消费物流事件，实时累计数据看板指标。
 */
@Component
@RocketMQMessageListener(
        topic = RocketMqConstants.TOPIC_LOGISTICS,
        consumerGroup = RocketMqConstants.GROUP_REPORT)
public class LogisticsEventConsumer implements RocketMQListener<LogisticsEvent> {

    @Autowired
    private ReportService reportService;

    @Override
    public void onMessage(LogisticsEvent event) {
        reportService.recordEvent(event);
    }
}
