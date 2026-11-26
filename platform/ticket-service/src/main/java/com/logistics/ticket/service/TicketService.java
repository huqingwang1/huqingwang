package com.logistics.ticket.service;

import com.logistics.platform.common.BizException;
import com.logistics.platform.common.PageResult;
import com.logistics.ticket.entity.Ticket;
import com.logistics.ticket.entity.TicketMessage;
import com.logistics.ticket.repository.TicketMessageRepository;
import com.logistics.ticket.repository.TicketRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

@Service
public class TicketService {

    @Autowired
    private TicketRepository ticketRepository;

    @Autowired
    private TicketMessageRepository messageRepository;

    /** 工单统计快照（管理端看板用） */
    public static class Stats {
        public long open;
        public long assigned;
        public long processing;
        public long resolved;
        public long closed;
        public long total;
    }

    /** 用户端转人工：创建 OPEN 工单（userId / username 来自网关注入，绝不可信前端传入）。 */
    public Ticket create(Long userId, String username, String type, String priority,
                         String title, String content, String orderNo) {
        Ticket t = new Ticket();
        t.setUserId(userId);
        t.setUsername(username);
        t.setType(type == null || type.isBlank() ? "OTHER" : type.toUpperCase());
        t.setPriority(priority == null || priority.isBlank() ? "MEDIUM" : priority.toUpperCase());
        t.setTitle(title == null ? "" : title);
        t.setContent(content == null ? "" : content);
        t.setOrderNo(orderNo);
        t.setStatus("OPEN");
        t.setCreatedAt(LocalDateTime.now());
        t.setUpdatedAt(LocalDateTime.now());
        Ticket saved = ticketRepository.save(t);
        // 把首次提交内容作为对话时间线的第一条消息，方便后续多轮追问/回复。
        addMessage(saved.getId(), "USER", userId, username, saved.getContent());
        return saved;
    }

    public List<Ticket> list(String status, String type, String keyword) {
        List<Ticket> all = ticketRepository.findAll();
        // 倒序：最新在前
        all.sort((a, b) -> b.getCreatedAt().compareTo(a.getCreatedAt()));
        if (status != null && !status.isBlank()) {
            all = all.stream().filter(t -> status.equalsIgnoreCase(t.getStatus())).toList();
        }
        if (type != null && !type.isBlank()) {
            all = all.stream().filter(t -> type.equalsIgnoreCase(t.getType())).toList();
        }
        if (keyword != null && !keyword.isBlank()) {
            String k = keyword.toLowerCase();
            all = all.stream().filter(t ->
                    (t.getTitle() != null && t.getTitle().toLowerCase().contains(k)) ||
                    (t.getContent() != null && t.getContent().toLowerCase().contains(k)) ||
                    (t.getUsername() != null && t.getUsername().toLowerCase().contains(k)) ||
                    (t.getOrderNo() != null && t.getOrderNo().toLowerCase().contains(k))
            ).toList();
        }
        return all;
    }

    /** 工单列表分页（在 list 的过滤/排序结果上切片）。page/size 均为 1 基。 */
    public PageResult<Ticket> listPage(String status, String type, String keyword, int page, int size) {
        int p = Math.max(1, page);
        int s = Math.min(100, Math.max(1, size));
        return PageResult.fromList(this.list(status, type, keyword), p, s);
    }

    public Ticket get(Long id) {
        return ticketRepository.findById(id)
                .orElseThrow(() -> new BizException("工单不存在 (id=" + id + ")"));
    }

    /** 查询并装配对话时间线。 */
    public Ticket getWithMessages(Long id) {
        Ticket t = get(id);
        t.setMessages(findMessages(id));
        return t;
    }

    /** 统计：当前用户的工单数（供 user-service 聚合） */
    public long countByUser(Long userId) {
        return ticketRepository.countByUserId(userId);
    }

    /** 用户端「我的工单」：仅返回本人工单，按创建时间倒序，并装配完整对话。 */
    public List<Ticket> myTickets(Long userId) {
        List<Ticket> list = ticketRepository.findByUserIdOrderByCreatedAtDesc(userId);
        for (Ticket t : list) {
            t.setMessages(findMessages(t.getId()));
        }
        return list;
    }

    /** 分配客服：状态 → ASSIGNED，记录 agentId / agentName。 */
    public Ticket assign(Long id, Long agentId, String agentName) {
        Ticket t = get(id);
        if ("CLOSED".equals(t.getStatus())) {
            throw new BizException("工单已关闭，无法分配");
        }
        t.setAgentId(agentId);
        t.setAgentName(agentName);
        t.setStatus("ASSIGNED");
        t.setUpdatedAt(LocalDateTime.now());
        return ticketRepository.save(t);
    }

    /** 处理 / 回复：状态 → PROCESSING，记录 reply，并追加到对话时间线。 */
    public Ticket process(Long id, Long agentId, String agentName, String reply) {
        Ticket t = get(id);
        if ("CLOSED".equals(t.getStatus())) {
            throw new BizException("工单已关闭，无法处理");
        }
        t.setReply(reply);
        t.setStatus("PROCESSING");
        t.setUpdatedAt(LocalDateTime.now());
        Ticket saved = ticketRepository.save(t);
        addMessage(saved.getId(), "AGENT", agentId, agentName, reply);
        saved.setMessages(findMessages(saved.getId()));
        return saved;
    }

    /** 用户追加留言：工单未关闭时可追加，已解决状态会重新变为处理中等待客服响应。 */
    public Ticket addUserMessage(Long id, Long userId, String username, String content) {
        Ticket t = get(id);
        if (!t.getUserId().equals(userId)) {
            throw new BizException("无权操作他人工单");
        }
        if ("CLOSED".equals(t.getStatus())) {
            throw new BizException("工单已关闭，无法追加留言");
        }
        if ("RESOLVED".equals(t.getStatus())) {
            t.setStatus("PROCESSING");
        }
        t.setUpdatedAt(LocalDateTime.now());
        Ticket saved = ticketRepository.save(t);
        addMessage(saved.getId(), "USER", userId, username, content);
        saved.setMessages(findMessages(saved.getId()));
        return saved;
    }

    /** 用户主动关闭自己的工单。 */
    public Ticket closeByUser(Long id, Long userId) {
        Ticket t = get(id);
        if (!t.getUserId().equals(userId)) {
            throw new BizException("无权操作他人工单");
        }
        if ("CLOSED".equals(t.getStatus())) {
            throw new BizException("工单已经关闭");
        }
        t.setStatus("CLOSED");
        t.setClosedAt(LocalDateTime.now());
        t.setUpdatedAt(LocalDateTime.now());
        return ticketRepository.save(t);
    }

    /** 关闭归档：状态 → CLOSED，记录 closedAt。 */
    public Ticket close(Long id) {
        Ticket t = get(id);
        t.setStatus("CLOSED");
        t.setClosedAt(LocalDateTime.now());
        t.setUpdatedAt(LocalDateTime.now());
        return ticketRepository.save(t);
    }

    /** 查询工单对话时间线。 */
    public List<TicketMessage> findMessages(Long ticketId) {
        return messageRepository.findByTicketIdOrderByCreatedAtAsc(ticketId);
    }

    /** 通用方法：追加一条消息。 */
    private TicketMessage addMessage(Long ticketId, String senderType, Long senderId, String senderName, String content) {
        TicketMessage m = new TicketMessage();
        m.setTicketId(ticketId);
        m.setSenderType(senderType);
        m.setSenderId(senderId);
        m.setSenderName(senderName);
        m.setContent(content);
        m.setCreatedAt(LocalDateTime.now());
        return messageRepository.save(m);
    }

    public Stats stats() {
        Stats s = new Stats();
        s.open = ticketRepository.countByStatus("OPEN");
        s.assigned = ticketRepository.countByStatus("ASSIGNED");
        s.processing = ticketRepository.countByStatus("PROCESSING");
        s.resolved = ticketRepository.countByStatus("RESOLVED");
        s.closed = ticketRepository.countByStatus("CLOSED");
        s.total = ticketRepository.count();
        return s;
    }
}
