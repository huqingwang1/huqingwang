package com.logistics.logistics.repository;

import com.logistics.logistics.entity.Waybill;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface WaybillRepository extends JpaRepository<Waybill, Long> {
    Optional<Waybill> findByExpressNo(String expressNo);

    /** 按订单号查运单（退款审核分流用：用户端只有 orderNo，没有 expressNo） */
    Optional<Waybill> findByOrderNo(String orderNo);
}
