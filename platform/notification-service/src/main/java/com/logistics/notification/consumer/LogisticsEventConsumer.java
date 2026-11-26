package com.logistics.notification.consumer;

import com.logistics.notification.service.NoticeService;
import com.logistics.platform.common.event.LogisticsEvent;
import com.logistics.platform.common.event.RocketMqConstants;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.core.RocketMQListener;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 消费物流状态变更事件，交给 NoticeService 生成并推送通知。
 */
@Component
@RocketMQMessageListener(
        topic = RocketMqConstants.TOPIC_LOGISTICS,
        consumerGroup = RocketMqConstants.GROUP_NOTIFICATION)
public class LogisticsEventConsumer implements RocketMQListener<LogisticsEvent> {

    @Autowired
    private NoticeService noticeService;

    @Override
    public void onMessage(LogisticsEvent event) {
        noticeService.handleEvent(event);
    }
}
