package com.logistics.ticket.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 工单消息：记录用户与客服之间的多轮对话。
 * 每一轮回复/追加都是一条独立消息，按时间顺序组成对话时间线。
 */
@Getter
@Setter
@Entity
@Table(name = "t_ticket_message")
public class TicketMessage {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 所属工单 ID */
    @Column(name = "ticket_id", nullable = false)
    private Long ticketId;

    /**
     * 发送者类型：USER（用户） / AGENT（客服/管理员）。
     * 不参与角色鉴权，仅用于前端展示与时间线排序。
     */
    @Column(nullable = false, length = 16)
    private String senderType;

    /** 发送者用户 ID */
    @Column(name = "sender_id")
    private Long senderId;

    /** 发送者名称 */
    @Column(name = "sender_name")
    private String senderName;

    /** 消息内容 */
    @Column(length = 2000)
    private String content;

    private LocalDateTime createdAt = LocalDateTime.now();
}
