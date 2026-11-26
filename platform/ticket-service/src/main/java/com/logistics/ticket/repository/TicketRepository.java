package com.logistics.ticket.repository;

import com.logistics.ticket.entity.Ticket;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface TicketRepository extends JpaRepository<Ticket, Long> {
    List<Ticket> findByStatus(String status);
    List<Ticket> findByUserId(Long userId);
    List<Ticket> findByUserIdOrderByCreatedAtDesc(Long userId);
    List<Ticket> findByOrderNo(String orderNo);
    long countByStatus(String status);
    long countByUserId(Long userId);
}
