package com.logistics.ticket.controller;

import com.logistics.platform.common.AgentOnly;
import com.logistics.platform.common.ErrorCode;
import com.logistics.platform.common.HeaderConstants;
import com.logistics.platform.common.PageResult;
import com.logistics.platform.common.Result;
import com.logistics.ticket.entity.Ticket;
import com.logistics.ticket.entity.TicketMessage;
import com.logistics.ticket.service.TicketService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/tickets")
public class TicketController {

    @Autowired
    private TicketService ticketService;

    /**
     * 聚合统计：当前用户的工单总数（供 user-service 调用）。
     * user-service 通过 X-User-Id 头转发鉴权；可选 userIdOverride 用于服务端聚合。
     */
    @GetMapping("/_count")
    public Result<Long> countMy(@RequestHeader(HeaderConstants.USER_ID) Long userId,
                                @RequestParam(required = false) Long userIdOverride) {
        Long uid = userIdOverride != null ? userIdOverride : userId;
        return Result.success(ticketService.countByUser(uid));
    }

    /**
     * 用户端「转人工」：提交工单。仅需登录（USER 角色），
     * userId / username 取自网关注入的 X-User-Id / X-User-Name 头，禁止前端伪造。
     */
    @PostMapping
    public Result<Ticket> create(
            @RequestHeader(HeaderConstants.USER_ID) Long userId,
            @RequestHeader(value = HeaderConstants.USER_NAME, defaultValue = "") String username,
            @Valid @RequestBody CreateReq req) {
        Ticket t = ticketService.create(userId, username, req.type, req.priority,
                req.title, req.content, req.orderNo);
        return Result.success(t);
    }

    /**
     * 用户端「我的工单」列表：仅返回当前登录用户本人提交的工单（含状态与客服回复）。
     * userId 取自网关注入的 X-User-Id 头，禁止前端传递 userId 参数，防止越权查看他人工单。
     * 不带 @AgentOnly，任何已登录用户（USER / AGENT / ADMIN）均可访问自己的工单。
     */
    @GetMapping("/my")
    public Result<List<Ticket>> myTickets(@RequestHeader(HeaderConstants.USER_ID) Long userId) {
        return Result.success(ticketService.myTickets(userId));
    }

    /** 工单列表（客服 / 管理员）。支持状态、类型、关键词筛选 + 分页。 */
    @AgentOnly
    @GetMapping
    public Result<PageResult<Ticket>> list(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String type,
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        return Result.success(ticketService.listPage(status, type, keyword, page, size));
    }

    /** 工单统计（管理端看板用）。必须在 /{id} 之前注册，避免被路径变量吞掉。 */
    @AgentOnly
    @GetMapping("/stats")
    public Result<TicketService.Stats> stats() {
        return Result.success(ticketService.stats());
    }

    /** 工单详情（含完整对话时间线）。 */
    @AgentOnly
    @GetMapping("/{id}")
    public Result<Ticket> detail(@PathVariable Long id) {
        return Result.success(ticketService.getWithMessages(id));
    }

    /** 分配客服：受理人即当前登录的 AGENT（X-User-Id / X-User-Name）。 */
    @AgentOnly
    @PostMapping("/{id}/assign")
    public Result<Ticket> assign(
            @PathVariable Long id,
            @RequestHeader(HeaderConstants.USER_ID) Long agentId,
            @RequestHeader(value = HeaderConstants.USER_NAME, defaultValue = "") String agentName) {
        return Result.success(ticketService.assign(id, agentId, agentName));
    }

    /** 处理 / 回复工单。 */
    @AgentOnly
    @PostMapping("/{id}/process")
    public Result<Ticket> process(@PathVariable Long id,
                                  @RequestHeader(HeaderConstants.USER_ID) Long agentId,
                                  @RequestHeader(value = HeaderConstants.USER_NAME, defaultValue = "") String agentName,
                                  @Valid @RequestBody ProcessReq req) {
        return Result.success(ticketService.process(id, agentId, agentName, req.reply));
    }

    /** 关闭归档工单。 */
    @AgentOnly
    @PostMapping("/{id}/close")
    public Result<Ticket> close(@PathVariable Long id) {
        return Result.success(ticketService.close(id));
    }

    /**
     * 用户端追加留言：工单所有者可在客服回复后继续提问/补充信息。
     * 仅允许工单所有者访问，userId 由网关注入。
     */
    @PostMapping("/{id}/messages")
    public Result<Ticket> addMessage(
            @PathVariable Long id,
            @RequestHeader(HeaderConstants.USER_ID) Long userId,
            @RequestHeader(value = HeaderConstants.USER_NAME, defaultValue = "") String username,
            @Valid @RequestBody MessageReq req) {
        return Result.success(ticketService.addUserMessage(id, userId, username, req.content));
    }

    /**
     * 查询工单对话时间线。
     * 仅允许工单所有者访问，防止越权查看他人工单沟通记录。
     */
    @GetMapping("/{id}/messages")
    public Result<List<TicketMessage>> messages(
            @PathVariable Long id,
            @RequestHeader(HeaderConstants.USER_ID) Long userId) {
        Ticket t = ticketService.get(id);
        if (!t.getUserId().equals(userId)) {
            return Result.fail(ErrorCode.FORBIDDEN, "无权查看他人工单");
        }
        return Result.success(ticketService.findMessages(id));
    }

    /**
     * 用户端主动结束工单：决定权在用户，只有工单所有者能关闭自己的工单。
     */
    @PostMapping("/{id}/close-user")
    public Result<Ticket> closeByUser(
            @PathVariable Long id,
            @RequestHeader(HeaderConstants.USER_ID) Long userId) {
        return Result.success(ticketService.closeByUser(id, userId));
    }

    public static class CreateReq {
        public String type;
        public String priority;
        @NotBlank public String title;
        @NotBlank public String content;
        public String orderNo;
    }

    public static class ProcessReq {
        @NotBlank public String reply;
    }

    public static class MessageReq {
        @NotBlank public String content;
    }
}
