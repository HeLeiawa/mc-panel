package com.mcpanel.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mcpanel.entity.Server;
import com.mcpanel.repository.ServerRepository;
import com.mcpanel.ssh.ExecResult;
import com.mcpanel.ssh.SshConnectionManager;
import com.mcpanel.ssh.SshUtils;
import org.apache.sshd.client.session.ClientSession;
import org.apache.sshd.sftp.client.SftpClient;
import org.apache.sshd.sftp.client.SftpClientFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class FileService {

    private static final long MAX_EDIT_BYTES = 2 * 1024 * 1024;

    private final ServerRepository repo;
    private final SshConnectionManager ssh;
    private final ObjectMapper mapper;

    public FileService(ServerRepository repo, SshConnectionManager ssh, ObjectMapper mapper) {
        this.repo = repo;
        this.ssh = ssh;
        this.mapper = mapper;
    }

    private Server requireServer(Long id) {
        return repo.findById(id).orElseThrow(() -> new RuntimeException("服务器不存在"));
    }

    private SftpClient openSftp(Server s) throws Exception {
        return ssh.openSftp(s);
    }

    public List<Map<String, Object>> list(Long id, String path) {
        Server s = requireServer(id);
        if (path == null || path.trim().isEmpty()) {
            throw new RuntimeException("路径不能为空，请检查服务器实例目录是否已填写");
        }
        try (SftpClient sftp = openSftp(s)) {
            List<SftpClient.DirEntry> entries = new ArrayList<>();
            for (SftpClient.DirEntry e : sftp.readDir(path)) {
                entries.add(e);
            }
            List<Map<String, Object>> result = new ArrayList<>();
            for (SftpClient.DirEntry e : entries) {
                String name = e.getFilename();
                if (".".equals(name) || "..".equals(name)) {
                    continue;
                }
                Map<String, Object> m = new HashMap<>();
                m.put("name", name);
                m.put("isDir", e.getAttributes().isDirectory());
                m.put("size", e.getAttributes().getSize());
                m.put("link", e.getAttributes().isSymbolicLink());
                long mtime = 0;
                try {
                    mtime = e.getAttributes().getModifyTime().toMillis() / 1000;
                } catch (Exception ignored) {
                }
                m.put("mtime", mtime);
                result.add(m);
            }
            result.sort((a, b) -> {
                boolean ad = (boolean) a.get("isDir");
                boolean bd = (boolean) b.get("isDir");
                if (ad != bd) {
                    return ad ? -1 : 1;
                }
                return ((String) a.get("name")).compareToIgnoreCase((String) b.get("name"));
            });
            return result;
        } catch (Exception e) {
            throw new RuntimeException("读取目录失败: " + e.getMessage());
        }
    }

    public String readFile(Long id, String path) {
        Server s = requireServer(id);
        try (SftpClient sftp = openSftp(s)) {
            try (InputStream in = sftp.read(path)) {
                ByteArrayOutputStream buf = new ByteArrayOutputStream();
                byte[] tmp = new byte[8192];
                int n;
                long total = 0;
                while ((n = in.read(tmp)) != -1) {
                    total += n;
                    if (total > MAX_EDIT_BYTES) {
                        throw new RuntimeException("文件过大（>2MB），不支持在线编辑");
                    }
                    buf.write(tmp, 0, n);
                }
                return buf.toString(StandardCharsets.UTF_8);
            }
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("读取文件失败: " + e.getMessage());
        }
    }

    public void writeFile(Long id, String path, String content) {
        Server s = requireServer(id);
        try (SftpClient sftp = openSftp(s)) {
            try (OutputStream out = sftp.write(path)) {
                out.write(content.getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception e) {
            throw new RuntimeException("保存文件失败: " + e.getMessage());
        }
    }

    public void upload(Long id, String path, MultipartFile file) {
        Server s = requireServer(id);
        String filename = file.getOriginalFilename();
        if (filename == null || filename.isEmpty()) {
            filename = "upload.bin";
        }
        String target = path.endsWith("/") ? path + filename : path + "/" + filename;
        try (SftpClient sftp = openSftp(s)) {
            try (OutputStream out = sftp.write(target)) {
                file.getInputStream().transferTo(out);
            }
        } catch (Exception e) {
            throw new RuntimeException("上传失败: " + e.getMessage());
        }
    }

    public void mkdir(Long id, String path, String name) {
        Server s = requireServer(id);
        try (SftpClient sftp = openSftp(s)) {
            sftp.mkdir(path + "/" + name);
        } catch (Exception e) {
            throw new RuntimeException("创建目录失败: " + e.getMessage());
        }
    }

    public void delete(Long id, String path) {
        Server s = requireServer(id);
        try (SftpClient sftp = openSftp(s)) {
            deleteRecursive(sftp, path);
        } catch (Exception e) {
            throw new RuntimeException("删除失败: " + e.getMessage());
        }
    }

    private void deleteRecursive(SftpClient sftp, String path) throws Exception {
        SftpClient.Attributes attrs = sftp.stat(path);
        if (attrs.isDirectory()) {
            for (SftpClient.DirEntry e : sftp.readDir(path)) {
                String n = e.getFilename();
                if (".".equals(n) || "..".equals(n)) {
                    continue;
                }
                deleteRecursive(sftp, path + "/" + n);
            }
            sftp.rmdir(path);
        } else {
            sftp.remove(path);
        }
    }

    public void rename(Long id, String oldPath, String newPath) {
        Server s = requireServer(id);
        try (SftpClient sftp = openSftp(s)) {
            sftp.rename(oldPath, newPath);
        } catch (Exception e) {
            throw new RuntimeException("重命名失败: " + e.getMessage());
        }
    }

    public Map<String, Object> diskUsage(Long id) {
        Server s = requireServer(id);
        try {
            ClientSession session = ssh.getSession(s);
            Map<String, Object> m = new HashMap<>();
            if ("WINDOWS".equals(s.getOsType())) {
                // wmic 比 PowerShell 快一个量级（PowerShell 启动本身就要 2-4 秒）
                ExecResult r = SshUtils.exec(session,
                        "wmic logicaldisk where \"DriveType=3\" get Caption,FreeSpace,Size /format:csv");
                java.util.List<Map<String, Object>> drives = parseWmic(r.getOutput());
                if (drives.isEmpty()) {
                    r = SshUtils.exec(session,
                            "powershell -NoProfile -NonInteractive -Command \"Get-PSDrive -PSProvider FileSystem | Where-Object { $_.Free -ne $null } | Select-Object Name,Used,Free | ConvertTo-Json -Compress\"");
                    String raw = r.getStdout().trim();
                    if (!raw.isEmpty()) {
                        JsonNode node = mapper.readTree(raw);
                        if (node.isObject()) {
                            node = mapper.createArrayNode().add(node);
                        }
                        for (JsonNode n : node) {
                            Map<String, Object> d = new HashMap<>();
                            d.put("name", n.path("Name").asText());
                            d.put("usedGb", toGb(n.path("Used").asLong(0)));
                            d.put("freeGb", toGb(n.path("Free").asLong(0)));
                            drives.add(d);
                        }
                    }
                }
                m.put("drives", drives);
                return m;
            }
            ExecResult r = SshUtils.exec(session,
                    "df -h --output=source,size,avail,pcent '" + s.getInstanceDir() + "' 2>/dev/null | tail -1");
            String raw = r.getOutput();
            m.put("raw", raw.trim());
            String[] parts = raw.trim().split("\\s+");
            if (parts.length >= 4) {
                m.put("size", parts[1]);
                m.put("avail", parts[2]);
                m.put("usedPercent", parts[3]);
            }
            return m;
        } catch (Exception e) {
            throw new RuntimeException("获取磁盘信息失败: " + e.getMessage());
        }
    }

    private double toGb(long bytes) {
        return Math.round(bytes / 1024.0 / 1024 / 1024 * 10) / 10.0;
    }

    /**
     * 解析 wmic logicaldisk CSV：Node,Caption,FreeSpace,Size
     */
    private java.util.List<Map<String, Object>> parseWmic(String out) {
        java.util.List<Map<String, Object>> drives = new java.util.ArrayList<>();
        for (String line : out.split("\\r?\\n")) {
            String t = line.trim();
            if (t.isEmpty() || t.startsWith("Node") || !t.contains(":")) {
                continue;
            }
            String[] parts = t.split(",");
            if (parts.length < 4) {
                continue;
            }
            try {
                String name = parts[1].trim().replace(":", "");
                long free = Long.parseLong(parts[2].trim());
                long size = Long.parseLong(parts[3].trim());
                Map<String, Object> d = new HashMap<>();
                d.put("name", name);
                d.put("usedGb", toGb(size - free));
                d.put("freeGb", toGb(free));
                drives.add(d);
            } catch (Exception ignored) {
            }
        }
        return drives;
    }
}
