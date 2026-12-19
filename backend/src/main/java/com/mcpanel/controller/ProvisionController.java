package com.mcpanel.controller;

import com.mcpanel.dto.ApiResponse;
import com.mcpanel.service.JavaInstallService;
import com.mcpanel.service.McProvisionService;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/mc")
public class ProvisionController {

    private final McProvisionService provisionService;
    private final JavaInstallService javaInstallService;

    public ProvisionController(McProvisionService provisionService, JavaInstallService javaInstallService) {
        this.provisionService = provisionService;
        this.javaInstallService = javaInstallService;
    }

    @GetMapping("/versions")
    public ApiResponse<List<String>> versions(@RequestParam String core,
                                              @RequestParam(required = false, defaultValue = "OFFICIAL") String source) {
        return ApiResponse.ok(provisionService.listVersions(core, source));
    }

    @PostMapping("/servers/{id}/provision")
    public ApiResponse<Map<String, String>> provision(@PathVariable Long id, @RequestBody Map<String, String> body) {
        String taskId = provisionService.startProvision(id, body.get("coreType"), body.get("version"), body.get("source"));
        return ApiResponse.ok(Map.of("taskId", taskId));
    }

    @PostMapping("/servers/{id}/switch-core")
    public ApiResponse<Map<String, String>> switchCore(@PathVariable Long id, @RequestBody Map<String, String> body) {
        String taskId = provisionService.switchCore(id, body.get("coreType"), body.get("version"));
        return ApiResponse.ok(Map.of("taskId", taskId));
    }

    @PostMapping("/servers/{id}/install-java")
    public ApiResponse<Map<String, String>> installJava(@PathVariable Long id) {
        return ApiResponse.ok(Map.of("taskId", javaInstallService.install(id)));
    }

    @GetMapping("/tasks/{taskId}/progress")
    public ApiResponse<Map<String, Object>> progress(@PathVariable String taskId) {
        try {
            return ApiResponse.ok(provisionService.progressMap(taskId));
        } catch (RuntimeException e) {
            return ApiResponse.ok(javaInstallService.progressMap(taskId));
        }
    }
}
