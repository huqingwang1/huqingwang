package com.logistics.user.config;

import com.logistics.user.entity.User;
import com.logistics.user.repository.UserRepository;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * 启动期数据播种：在应用启动早期（@PostConstruct，早于 Tomcat 接收请求）确保
 * 系统保留账号（app.admin-usernames / app.agent-usernames）一定存在且角色正确。
 *
 * 配合 UserService.register 对保留名的拦截，彻底消除「H2 清空后谁先注册 admin 谁就是管理员」的竞态提权。
 * 播种密码取自配置（默认 adminpass / agentpass），生产可通过环境变量 SEED_ADMIN_PASSWORD 覆盖为强口令。
 */
@Component
public class DataSeeder {

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Value("${app.admin-usernames:}")
    private String adminUsernames;

    @Value("${app.agent-usernames:}")
    private String agentUsernames;

    @Value("${app.seed-admin-password:adminpass}")
    private String seedAdminPassword;

    @Value("${app.seed-agent-password:agentpass}")
    private String seedAgentPassword;

    @PostConstruct
    public void seed() {
        seedList(adminUsernames, "USER,ADMIN", seedAdminPassword);
        seedList(agentUsernames, "USER,AGENT", seedAgentPassword);
    }

    private void seedList(String list, String roles, String password) {
        if (list == null || list.isBlank()) {
            return;
        }
        for (String raw : list.split(",")) {
            String name = raw.trim();
            if (name.isBlank()) {
                continue;
            }
            if (userRepository.findByUsername(name).isEmpty()) {
                User u = new User();
                u.setUsername(name);
                u.setPassword(passwordEncoder.encode(password));
                u.setRoles(roles);
                userRepository.save(u);
            }
        }
    }
}
