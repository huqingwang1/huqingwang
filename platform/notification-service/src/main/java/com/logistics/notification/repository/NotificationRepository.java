package com.logistics.notification.repository;

import com.logistics.notification.entity.Notification;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface NotificationRepository extends JpaRepository<Notification, Long> {

    List<Notification> findByExpressNo(String expressNo);

    /** 当前用户的全部通知（按时间倒序） */
    List<Notification> findByUserIdOrderByCreatedAtDesc(Long userId);

    /** 当前用户的未读通知数 */
    long countByUserIdAndReadAtIsNull(Long userId);

    /** 幂等键是否已存在（支付/退款通知去重用；null 键不查） */
    boolean existsByDedupKey(String dedupKey);
}
