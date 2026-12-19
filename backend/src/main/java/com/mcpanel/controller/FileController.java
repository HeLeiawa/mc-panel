package com.mcpanel.controller;

import com.mcpanel.dto.ApiResponse;
import com.mcpanel.service.FileService;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/files/{id}")
public class FileController {

    private final FileService fileService;

    public FileController(FileService fileService) {
        this.fileService = fileService;
    }

    @GetMapping("/list")
    public ApiResponse<List<Map<String, Object>>> list(@PathVariable Long id, @RequestParam String path) {
        return ApiResponse.ok(fileService.list(id, path));
    }

    @GetMapping("/read")
    public ApiResponse<String> read(@PathVariable Long id, @RequestParam String path) {
        return ApiResponse.ok(fileService.readFile(id, path));
    }

    @PutMapping("/write")
    public ApiResponse<Void> write(@PathVariable Long id, @RequestParam String path, @RequestBody Map<String, String> body) {
        fileService.writeFile(id, path, body.get("content"));
        return ApiResponse.ok();
    }

    @PostMapping("/upload")
    public ApiResponse<Void> upload(@PathVariable Long id, @RequestParam String path,
                                    @RequestParam("file") MultipartFile file) {
        fileService.upload(id, path, file);
        return ApiResponse.ok();
    }

    @PostMapping("/mkdir")
    public ApiResponse<Void> mkdir(@PathVariable Long id, @RequestBody Map<String, String> body) {
        fileService.mkdir(id, body.get("path"), body.get("name"));
        return ApiResponse.ok();
    }

    @DeleteMapping
    public ApiResponse<Void> delete(@PathVariable Long id, @RequestParam String path) {
        fileService.delete(id, path);
        return ApiResponse.ok();
    }

    @PostMapping("/rename")
    public ApiResponse<Void> rename(@PathVariable Long id, @RequestBody Map<String, String> body) {
        fileService.rename(id, body.get("oldPath"), body.get("newPath"));
        return ApiResponse.ok();
    }

    @GetMapping("/disk")
    public ApiResponse<Map<String, Object>> disk(@PathVariable Long id) {
        return ApiResponse.ok(fileService.diskUsage(id));
    }
}
