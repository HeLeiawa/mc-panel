package com.mcpanel.controller;

import com.mcpanel.dto.ApiResponse;
import com.mcpanel.service.MinlightService;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/minlight")
public class MinlightController {

    private final MinlightService minlightService;

    public MinlightController(MinlightService minlightService) {
        this.minlightService = minlightService;
    }

    @GetMapping("/library")
    public ApiResponse<Map<String, Object>> library() {
        return ApiResponse.ok(minlightService.listLibrary());
    }

    @GetMapping("/plugins")
    public ApiResponse<Map<String, Object>> plugins() {
        return ApiResponse.ok(minlightService.listPlugins());
    }

    @PostMapping("/servers/{id}/install-library")
    public ApiResponse<Map<String, String>> installLibrary(@PathVariable Long id, @RequestBody Map<String, String> body) {
        return ApiResponse.ok(Map.of("taskId", minlightService.installLibrary(id, body.get("slug"))));
    }

    @PostMapping("/servers/{id}/install-plugin")
    public ApiResponse<Map<String, String>> installPlugin(@PathVariable Long id, @RequestBody Map<String, String> body) {
        return ApiResponse.ok(Map.of("taskId", minlightService.installPlugin(id, body.get("author"), body.get("name"))));
    }

    @GetMapping("/games")
    public ApiResponse<List<String>> games() {
        return ApiResponse.ok(minlightService.gameVersions());
    }
}
