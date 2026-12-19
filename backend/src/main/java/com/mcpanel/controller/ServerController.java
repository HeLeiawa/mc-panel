package com.mcpanel.controller;

import com.mcpanel.dto.ApiResponse;
import com.mcpanel.entity.Server;
import com.mcpanel.service.ConsoleService;
import com.mcpanel.service.MetricsService;
import com.mcpanel.service.ServerInspectService;
import com.mcpanel.service.ServerService;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/servers")
public class ServerController {

    private final ServerService serverService;
    private final ConsoleService consoleService;
    private final MetricsService metricsService;
    private final ServerInspectService inspectService;

    public ServerController(ServerService serverService, ConsoleService consoleService,
                            MetricsService metricsService, ServerInspectService inspectService) {
        this.serverService = serverService;
        this.consoleService = consoleService;
        this.metricsService = metricsService;
        this.inspectService = inspectService;
    }

    @GetMapping("/{id}/inspect")
    public ApiResponse<Map<String, Object>> inspect(@PathVariable Long id) {
        return ApiResponse.ok(inspectService.inspect(id));
    }

    @GetMapping("/{id}/metrics")
    public ApiResponse<Map<String, Object>> metrics(@PathVariable Long id) {
        return ApiResponse.ok(metricsService.metrics(id));
    }

    @PostMapping("/{id}/command")
    public ApiResponse<Map<String, String>> command(@PathVariable Long id, @RequestBody Map<String, String> body) {
        String cmd = body.get("command");
        if (cmd == null || cmd.trim().isEmpty()) {
            return ApiResponse.error("命令不能为空");
        }
        Server s = serverService.getRaw(id);
        String out = consoleService.sendCommand(s, cmd);
        return ApiResponse.ok(Map.of("output", out == null ? "" : out));
    }

    @GetMapping
    public ApiResponse<List<Server>> list() {
        return ApiResponse.ok(serverService.list());
    }

    @GetMapping("/{id}")
    public ApiResponse<Server> get(@PathVariable Long id) {
        return ApiResponse.ok(serverService.get(id));
    }

    @PostMapping
    public ApiResponse<Server> create(@RequestBody Server server) {
        return ApiResponse.ok(serverService.create(server));
    }

    @PutMapping("/{id}")
    public ApiResponse<Server> update(@PathVariable Long id, @RequestBody Server server) {
        return ApiResponse.ok(serverService.update(id, server));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable Long id) {
        serverService.delete(id);
        return ApiResponse.ok();
    }

    @PostMapping("/{id}/test")
    public ApiResponse<Map<String, Object>> test(@PathVariable Long id) {
        return ApiResponse.ok(serverService.testConnection(id));
    }

    @GetMapping("/{id}/status")
    public ApiResponse<Map<String, Object>> status(@PathVariable Long id) {
        return ApiResponse.ok(serverService.status(id));
    }

    @PostMapping("/{id}/start")
    public ApiResponse<Void> start(@PathVariable Long id) {
        serverService.start(id);
        return ApiResponse.ok();
    }

    @PostMapping("/{id}/stop")
    public ApiResponse<Void> stop(@PathVariable Long id) {
        serverService.stop(id);
        return ApiResponse.ok();
    }

    @PostMapping("/{id}/restart")
    public ApiResponse<Void> restart(@PathVariable Long id) {
        serverService.restart(id);
        return ApiResponse.ok();
    }

    @PostMapping("/{id}/kill")
    public ApiResponse<Void> kill(@PathVariable Long id) {
        serverService.kill(id);
        return ApiResponse.ok();
    }
}
