package com.mcpanel.controller;

import com.mcpanel.dto.ApiResponse;
import com.mcpanel.entity.Backup;
import com.mcpanel.service.BackupService;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/backups/{serverId}")
public class BackupController {

    private final BackupService backupService;

    public BackupController(BackupService backupService) {
        this.backupService = backupService;
    }

    @GetMapping
    public ApiResponse<List<Backup>> list(@PathVariable Long serverId) {
        return ApiResponse.ok(backupService.list(serverId));
    }

    @PostMapping
    public ApiResponse<Map<String, Object>> create(@PathVariable Long serverId, @RequestBody Map<String, String> body) {
        return ApiResponse.ok(backupService.create(serverId, body.get("scope"), body.get("name")));
    }

    @PostMapping("/{backupId}/restore")
    public ApiResponse<Void> restore(@PathVariable Long serverId, @PathVariable Long backupId) {
        backupService.restore(serverId, backupId);
        return ApiResponse.ok();
    }

    @DeleteMapping("/{backupId}")
    public ApiResponse<Void> delete(@PathVariable Long serverId, @PathVariable Long backupId) {
        backupService.delete(backupId);
        return ApiResponse.ok();
    }
}
