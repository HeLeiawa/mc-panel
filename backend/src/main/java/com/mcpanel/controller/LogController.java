package com.mcpanel.controller;

import com.mcpanel.dto.ApiResponse;
import com.mcpanel.service.LogService;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/servers/{id}/logs")
public class LogController {

    private final LogService logService;

    public LogController(LogService logService) {
        this.logService = logService;
    }

    @GetMapping("/files")
    public ApiResponse<List<Map<String, Object>>> files(@PathVariable Long id) {
        return ApiResponse.ok(logService.listFiles(id));
    }

    @GetMapping
    public ApiResponse<Map<String, Object>> read(@PathVariable Long id,
                                                 @RequestParam(required = false) String file,
                                                 @RequestParam(required = false, defaultValue = "500") int lines,
                                                 @RequestParam(required = false) String keyword) {
        return ApiResponse.ok(logService.read(id, file, lines, keyword));
    }
}
