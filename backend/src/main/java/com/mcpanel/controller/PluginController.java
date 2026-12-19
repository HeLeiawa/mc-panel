package com.mcpanel.controller;

import com.mcpanel.dto.ApiResponse;
import com.mcpanel.service.PluginService;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/plugins/{id}")
public class PluginController {

    private final PluginService pluginService;

    public PluginController(PluginService pluginService) {
        this.pluginService = pluginService;
    }

    @GetMapping
    public ApiResponse<List<Map<String, Object>>> list(@PathVariable Long id) {
        return ApiResponse.ok(pluginService.list(id));
    }

    @PostMapping("/upload")
    public ApiResponse<Void> upload(@PathVariable Long id, @RequestParam("file") MultipartFile file) {
        pluginService.upload(id, file);
        return ApiResponse.ok();
    }

    @DeleteMapping
    public ApiResponse<Void> delete(@PathVariable Long id, @RequestParam String name) {
        pluginService.delete(id, name);
        return ApiResponse.ok();
    }

    @PostMapping("/toggle")
    public ApiResponse<Void> toggle(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        pluginService.toggle(id, String.valueOf(body.get("name")), Boolean.TRUE.equals(body.get("enabled")));
        return ApiResponse.ok();
    }
}
