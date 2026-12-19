package com.mcpanel.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * 启动安全检查：检测是否仍在使用内置的开发默认凭据，并在日志里给出醒目提醒。
 */
@Component
public class StartupSecurityCheck implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(StartupSecurityCheck.class);

    private final Environment env;

    public StartupSecurityCheck(Environment env) {
        this.env = env;
    }

    @Override
    public void run(ApplicationArguments args) {
        String jwt = env.getProperty("mcpanel.jwt.secret", "");
        String key = env.getProperty("mcpanel.crypto.key", "");
        String pass = env.getProperty("mcpanel.admin.password", "");
        if (jwt.contains("dev-secret") || key.contains("aes-key-32bytes") || "admin123".equals(pass)) {
            log.warn("==============================================================");
            log.warn(" 检测到默认开发凭据，请立即设置环境变量后再用于生产：");
            log.warn("   MC_PANEL_JWT_SECRET / MC_PANEL_CRYPTO_KEY / MC_PANEL_ADMIN_PASS");
            log.warn(" 否则任何能访问本面板的人都可以登录并操作你的服务器。");
            log.warn("==============================================================");
        }
        if (env.getProperty("mcpanel.minlight.api-key", "").isBlank()) {
            log.info("未配置 MC_PANEL_MINLIGHT_KEY，Minlight 模组库/插件库功能不可用（不影响其它功能）。");
        }
    }
}
