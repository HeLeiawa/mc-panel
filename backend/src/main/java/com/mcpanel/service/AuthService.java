package com.mcpanel.service;

import com.mcpanel.entity.User;
import com.mcpanel.repository.UserRepository;
import com.mcpanel.security.JwtUtil;
import com.mcpanel.security.PasswordUtil;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import jakarta.annotation.PostConstruct;
import java.util.HashMap;
import java.util.Map;

@Service
public class AuthService {

    private final UserRepository userRepository;
    private final JwtUtil jwtUtil;
    private final String adminUser;
    private final String adminPass;
    private final boolean adminReset;

    public AuthService(UserRepository userRepository,
                       JwtUtil jwtUtil,
                       @Value("${mcpanel.admin.username}") String adminUser,
                       @Value("${mcpanel.admin.password}") String adminPass,
                       @Value("${mcpanel.admin.reset:false}") boolean adminReset) {
        this.userRepository = userRepository;
        this.jwtUtil = jwtUtil;
        this.adminUser = adminUser;
        this.adminPass = adminPass;
        this.adminReset = adminReset;
    }

    @PostConstruct
    public void initAdmin() {
        var existing = userRepository.findByUsername(adminUser);
        if (existing.isEmpty()) {
            User admin = new User();
            admin.setUsername(adminUser);
            admin.setPasswordHash(PasswordUtil.hash(adminPass));
            admin.setRole("ADMIN");
            userRepository.save(admin);
            return;
        }
        // MC_PANEL_ADMIN_RESET=true 时强制把密码改回环境变量里的值（忘记密码时的自救开关）
        if (adminReset) {
            User user = existing.get();
            user.setPasswordHash(PasswordUtil.hash(adminPass));
            userRepository.save(user);
        }
    }

    public void changePassword(String oldPassword, String newPassword) {
        if (newPassword == null || newPassword.length() < 6) {
            throw new RuntimeException("新密码至少 6 位");
        }
        User user = userRepository.findByUsername(adminUser)
                .orElseThrow(() -> new RuntimeException("用户不存在"));
        if (!PasswordUtil.verify(oldPassword, user.getPasswordHash())) {
            throw new RuntimeException("原密码错误");
        }
        user.setPasswordHash(PasswordUtil.hash(newPassword));
        userRepository.save(user);
    }

    public Map<String, Object> login(String username, String password) {
        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new RuntimeException("用户名或密码错误"));
        if (!PasswordUtil.verify(password, user.getPasswordHash())) {
            throw new RuntimeException("用户名或密码错误");
        }
        String token = jwtUtil.generateToken(user.getId(), user.getUsername());
        Map<String, Object> result = new HashMap<>();
        result.put("token", token);
        result.put("username", user.getUsername());
        result.put("role", user.getRole());
        return result;
    }
}
