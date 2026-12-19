package com.mcpanel.service;

import com.mcpanel.entity.Server;
import com.mcpanel.repository.ServerRepository;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;

/**
 * 模组/插件管理：本质是文件管理作用在 plugins/ 或 mods/ 目录上的特化。
 */
@Service
public class PluginService {

    private final ServerRepository repo;
    private final FileService fileService;

    public PluginService(ServerRepository repo, FileService fileService) {
        this.repo = repo;
        this.fileService = fileService;
    }

    private Server requireServer(Long id) {
        return repo.findById(id).orElseThrow(() -> new RuntimeException("服务器不存在"));
    }

    private String pluginDir(Server s) {
        String core = s.getCoreType() == null ? "PAPER" : s.getCoreType().toUpperCase();
        if ("FABRIC".equals(core) || "FORGE".equals(core)) {
            return "mods";
        }
        return "plugins";
    }

    private String dirPath(Server s) {
        return s.getInstanceDir() + "/" + pluginDir(s);
    }

    public List<Map<String, Object>> list(Long id) {
        Server s = requireServer(id);
        try {
            return fileService.list(id, dirPath(s));
        } catch (Exception e) {
            throw new RuntimeException("读取插件目录失败: " + e.getMessage());
        }
    }

    public void upload(Long id, MultipartFile file) {
        Server s = requireServer(id);
        fileService.upload(id, dirPath(s), file);
    }

    public void delete(Long id, String name) {
        Server s = requireServer(id);
        fileService.delete(id, dirPath(s) + "/" + name);
    }

    public void toggle(Long id, String name, boolean enabled) {
        Server s = requireServer(id);
        String base = dirPath(s) + "/" + name;
        if (enabled) {
            if (name.endsWith(".disabled")) {
                String newName = name.substring(0, name.length() - ".disabled".length());
                fileService.rename(id, base, dirPath(s) + "/" + newName);
            }
        } else {
            if (!name.endsWith(".disabled")) {
                fileService.rename(id, base, base + ".disabled");
            }
        }
    }
}
