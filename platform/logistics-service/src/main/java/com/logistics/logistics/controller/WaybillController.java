package com.logistics.logistics.controller;

import com.logistics.logistics.entity.Waybill;
import com.logistics.logistics.service.LogisticsService;
import com.logistics.platform.common.AdminOnly;
import com.logistics.platform.common.BizException;
import com.logistics.platform.common.ErrorCode;
import com.logistics.platform.common.InternalApi;
import com.logistics.platform.common.PageResult;
import com.logistics.platform.common.Result;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/waybills")
public class WaybillController {

    @Autowired
    private LogisticsService logisticsService;

    /**
     * 校验内部服务调用令牌：缺失或不匹配一律 403。
     * 网关已对 logistics 路由剥离外网传入的 X-Internal-Token，故只有内网直连
     * 127.0.0.1 调用（order-service / payment-service 主动带头）才能通过。
     */
    private void assertInternal(@RequestHeader(value = InternalApi.HEADER, required = false) String token) {
        if (token == null || !token.equals(InternalApi.TOKEN)) {
            throw new BizException(ErrorCode.FORBIDDEN, "仅限内部服务调用");
        }
    }

    /** 当前请求是否管理员（据网关注入的 X-User-Roles 判定）。 */
    private static boolean isAdmin(String roles) {
        return roles != null && roles.contains("ADMIN");
    }

    /**
     * 校验运单读权限：仅【归属用户本人】或【管理员】或【内部服务】可查看，
     * 防止越权读取他人收件人姓名/手机号/地址（Broken Access Control + 隐私泄露）。
     *
     * <p>运单自带 owner userId，无需跨服务反查归属。
     * userId 为 null（老数据/建单时未透传）时放行，保持向后兼容。</p>
     *
     * <p>内部服务（ai-service 直连 8084 查快递轨迹）不带用户身份，
     * 用 {@link InternalApi#HEADER} 令牌放行 —— 与写接口同一套模型，
     * 且网关会剥离外网伪造的该头。</p>
     */
    private void assertCanReadWaybill(Waybill w, Long userId, String roles, String token) {
        if (isAdmin(roles)) return;
        if (token != null && token.equals(InternalApi.TOKEN)) return;
        if (w.getUserId() != null && (userId == null || !w.getUserId().equals(userId))) {
            throw new BizException(ErrorCode.FORBIDDEN, "无权查看他人运单");
        }
    }

    /** 创建运单（仅 order-service 内部调用） */
    @PostMapping
    public Result<Waybill> create(@RequestHeader(value = InternalApi.HEADER, required = false) String token,
                                  @Valid @RequestBody LogisticsService.CreateWaybillReq req) {
        assertInternal(token);
        return Result.success(logisticsService.create(req));
    }

    /** 查询运单：仅归属用户本人 / 管理员 / 内部服务可读（防越权查他人收件人电话）。 */
    @GetMapping("/{expressNo}")
    public Result<Waybill> query(@PathVariable String expressNo,
                                 @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                 @RequestHeader(value = "X-User-Roles", required = false) String roles,
                                 @RequestHeader(value = InternalApi.HEADER, required = false) String token) {
        Waybill w = logisticsService.query(expressNo);
        assertCanReadWaybill(w, userId, roles, token);
        return Result.success(w);
    }

    /** 用户端轨迹查询：仅归属用户本人 / 管理员 / 内部服务可读。返回带时间线的轨迹信息。 */
    @GetMapping("/{expressNo}/track")
    public Result<LogisticsService.TrackResult> track(@PathVariable String expressNo,
                                                      @RequestHeader(value = "X-User-Id", required = false) Long userId,
                                                      @RequestHeader(value = "X-User-Roles", required = false) String roles,
                                                      @RequestHeader(value = InternalApi.HEADER, required = false) String token) {
        assertCanReadWaybill(logisticsService.query(expressNo), userId, roles, token);
        return Result.success(logisticsService.track(expressNo));
    }

    /**
     * 按订单号查运单（payment-service 退款审核分流调用）。
     * 注意路径必须声明在 /{expressNo} 之前，避免被当作 expressNo 匹配。
     * 仅内部服务可调：外网用户若能按订单号遍历，同样会泄露他人收件人信息。
     */
    @GetMapping("/order/{orderNo}")
    public Result<Waybill> byOrderNo(@RequestHeader(value = InternalApi.HEADER, required = false) String token,
                                     @PathVariable String orderNo) {
        assertInternal(token);
        Waybill w = logisticsService.queryByOrderNo(orderNo);
        if (w == null) {
            return Result.fail(404, "该订单尚未生成运单");
        }
        return Result.success(w);
    }

    /** 推进物流状态：仅管理员经网关可操作（防普通用户伪造签收/异常）。 */
    @AdminOnly
    @PostMapping("/{expressNo}/status")
    public Result<Waybill> changeStatus(@PathVariable String expressNo,
                                         @RequestParam String status,
                                         @RequestParam(required = false) String exceptionType,
                                         @RequestParam(required = false) String detail) {
        return Result.success(logisticsService.changeStatus(expressNo, status, exceptionType, detail));
    }

    /** 取消运单：仅 order-service 在订单取消后内部同步调用。 */
    @PutMapping("/{expressNo}/cancel")
    public Result<Waybill> cancel(@RequestHeader(value = InternalApi.HEADER, required = false) String token,
                                  @PathVariable String expressNo) {
        assertInternal(token);
        return Result.success(logisticsService.cancel(expressNo));
    }

    /** 更新运单标签（加急/备注）：仅 order-service 内部同步调用。 */
    @PutMapping("/{expressNo}/tags")
    public Result<Waybill> updateTags(@RequestHeader(value = InternalApi.HEADER, required = false) String token,
                                      @PathVariable String expressNo,
                                      @RequestBody TagUpdateReq req) {
        assertInternal(token);
        return Result.success(logisticsService.updateTags(expressNo, req.getUrgent(), req.getRemark()));
    }

    @lombok.Data
    public static class TagUpdateReq {
        private Boolean urgent;
        private String remark;
    }

    /** 运单分页列表（管理端）：全平台运单含他人收件人信息，仅管理员可访问。 */
    @AdminOnly
    @GetMapping
    public Result<PageResult<Waybill>> all(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        return Result.success(logisticsService.page(page, size));
    }
}
