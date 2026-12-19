package com.mcpanel.ws;

import com.mcpanel.entity.Server;
import com.mcpanel.repository.ServerRepository;
import com.mcpanel.security.JwtUtil;
import com.mcpanel.service.ConsoleService;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * 控制台 WebSocket：客户端订阅某服务器的日志流，并可发送命令。
 */
@Component
public class ConsoleWebSocketHandler extends TextWebSocketHandler {

    private final ConsoleService consoleService;
    private final ServerRepository serverRepository;
    private final JwtUtil jwtUtil;

    private final Map<WebSocketSession, Long> sessionServer = new ConcurrentHashMap<>();
    private final Map<WebSocketSession, Consumer<String>> sinks = new ConcurrentHashMap<>();

    public ConsoleWebSocketHandler(ConsoleService consoleService, ServerRepository serverRepository, JwtUtil jwtUtil) {
        this.consoleService = consoleService;
        this.serverRepository = serverRepository;
        this.jwtUtil = jwtUtil;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        if (!authorized(session)) {
            session.close(CloseStatus.POLICY_VIOLATION.withReason("unauthorized"));
            return;
        }
        Long serverId = extractServerId(session);
        Server server = serverRepository.findById(serverId).orElse(null);
        if (server == null) {
            session.close(CloseStatus.NOT_ACCEPTABLE);
            return;
        }
        Consumer<String> sink = text -> {
            try {
                synchronized (session) {
                    session.sendMessage(new TextMessage(text));
                }
            } catch (Exception ignored) {
            }
        };
        sessionServer.put(session, serverId);
        sinks.put(session, sink);
        consoleService.subscribe(server, sink);
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws Exception {
        Long serverId = sessionServer.get(session);
        if (serverId == null) {
            return;
        }
        Server server = serverRepository.findById(serverId).orElse(null);
        if (server == null) {
            return;
        }
        String cmd = message.getPayload();
        try {
            String response = consoleService.sendCommand(server, cmd);
            if (response != null && !response.isEmpty()) {
                synchronized (session) {
                    session.sendMessage(new TextMessage("\n" + response));
                }
            }
        } catch (Exception e) {
            synchronized (session) {
                session.sendMessage(new TextMessage("\n[面板] 命令执行失败: " + e.getMessage()));
            }
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) throws Exception {
        Long serverId = sessionServer.remove(session);
        Consumer<String> sink = sinks.remove(session);
        if (serverId != null && sink != null) {
            consoleService.unsubscribe(serverId, sink);
        }
    }

    private Long extractServerId(WebSocketSession session) {
        String path = session.getUri().getPath();
        String[] parts = path.split("/");
        return Long.parseLong(parts[parts.length - 1]);
    }

    /**
     * 控制台 WebSocket 鉴权：从 query 读取 JWT（浏览器 WebSocket 无法自定义 Header）。
     */
    private boolean authorized(WebSocketSession session) {
        try {
            String query = session.getUri() == null ? null : session.getUri().getQuery();
            if (query == null) {
                return false;
            }
            for (String kv : query.split("&")) {
                if (kv.startsWith("token=")) {
                    String token = URLDecoder.decode(kv.substring("token=".length()), StandardCharsets.UTF_8);
                    return jwtUtil.validate(token);
                }
            }
            return false;
        } catch (Exception e) {
            return false;
        }
    }
}
