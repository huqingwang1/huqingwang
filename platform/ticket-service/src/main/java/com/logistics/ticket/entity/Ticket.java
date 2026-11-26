package com.logistics.ticket.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 工单：用户「转人工」或提交问题后生成，由客服（AGENT）分配、处理、关闭归档。
 */
@Getter
@Setter
@Entity
@Table(name = "t_ticket")
public class Ticket {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 提交用户 ID（X-User-Id 注入，禁止前端伪造） */
    private Long userId;

    /** 提交用户名 */
    private String username;

    /** 关联订单号（可选，用户可在转人工时附带） */
    private String orderNo;

    /** 工单类型：CONSULT / COMPLAINT / EXCEPTION / OTHER */
    private String type = "OTHER";

    /** 优先级：LOW / MEDIUM / HIGH / URGENT */
    private String priority = "MEDIUM";

    /** 状态：OPEN / ASSIGNED / PROCESSING / RESOLVED / CLOSED */
    private String status = "OPEN";

    private String title;

    @Column(length = 2000)
    private String content;

    /** 受理客服 ID（X-User-Id 注入） */
    private Long agentId;

    /** 受理客服名 */
    private String agentName;

    /** 客服处理回复 */
    @Column(length = 2000)
    private String reply;

    private LocalDateTime createdAt = LocalDateTime.now();
    private LocalDateTime updatedAt = LocalDateTime.now();
    private LocalDateTime closedAt;

    /** 对话时间线（非持久化，由 service/controller 装配后返回给前端）。 */
    @Transient
    private List<TicketMessage> messages = new ArrayList<>();
}
