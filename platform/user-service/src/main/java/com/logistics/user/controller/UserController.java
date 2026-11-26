package com.logistics.user.controller;

import com.logistics.platform.common.BizException;
import com.logistics.platform.common.Result;
import com.logistics.user.entity.User;
import com.logistics.user.service.UserService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

/**
 * 当前用户接口。X-User-Id 由 Gateway 鉴权过滤器注入。
 */
@RestController
@RequestMapping("/user")
public class UserController {

    @Autowired
    private UserService userService;

    @GetMapping("/me")
    public Result<UserInfo> me(@RequestHeader("X-User-Id") Long userId) {
        User u = userService.load(userId);
        return Result.success(new UserInfo(u.getId(), u.getUsername(), u.getRoles(), u.getPhone()));
    }

    /**
     * 用户端：修改个人资料（昵称=username 不允许改；phone 可改；password 改需旧密码校验）。
     * POST /user/me/update { phone, oldPassword?, newPassword? }
     */
    @PutMapping("/me/update")
    public Result<UserInfo> updateMe(@RequestHeader("X-User-Id") Long userId,
                                     @RequestHeader(value = "Authorization", required = false) String authz,
                                     @RequestBody UpdateMeReq req) {
        User updated = userService.updateMe(userId, authz, req);
        return Result.success(new UserInfo(updated.getId(), updated.getUsername(),
                updated.getRoles(), updated.getPhone()));
    }

    /**
     * 用户端：聚合统计（订单数 / 工单数 / 通知未读数）。
     * 前端个人中心展示用，避免前端跨服务 3 调用。
     */
    @GetMapping("/me/stats")
    public Result<java.util.Map<String, Long>> stats(@RequestHeader("X-User-Id") Long userId) {
        return Result.success(userService.stats(userId));
    }

    public record UserInfo(Long id, String username, String roles, String phone) {
    }

    /** 修改资料入参：仅 phone / 改密字段 */
    public static class UpdateMeReq {
        public String phone;
        public String oldPassword;
        public String newPassword;
    }
}

