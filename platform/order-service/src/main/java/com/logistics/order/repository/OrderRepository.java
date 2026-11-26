package com.logistics.order.repository;

import com.logistics.order.entity.Order;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface OrderRepository extends JpaRepository<Order, Long> {
    List<Order> findByUserId(Long userId);

    /** 按订单号查重（用于天然幂等：重复提交同一 orderNo 返回已有订单）。 */
    java.util.Optional<Order> findByOrderNo(String orderNo);

    /** 管理端订单列表分页：按状态筛选。 */
    Page<Order> findByStatus(String status, Pageable pageable);

    /** 管理端订单列表分页：状态属于给定集合（用于「已完成」聚合）。 */
    Page<Order> findByStatusIn(List<String> statuses, Pageable pageable);
}
