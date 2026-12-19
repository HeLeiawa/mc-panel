package com.mcpanel.service;

import com.mcpanel.entity.Server;
import com.mcpanel.repository.ServerRepository;
import com.mcpanel.ssh.SshConnectionManager;
import org.apache.sshd.client.session.ClientSession;
import org.apache.sshd.sftp.client.SftpClient;
import org.apache.sshd.sftp.client.SftpClientFactory;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 服务器日志查询：列出 logs 目录文件、按行数/关键词读取。
 */
@Service
public class LogService {

    private static final long MAX_READ_BYTES = 4L * 1024 * 1024;

    private final ServerRepository repo;
    private final SshConnectionManager ssh;

    public LogService(ServerRepository repo, SshConnectionManager ssh) {
        this.repo = repo;
        this.ssh = ssh;
    }

    private Server requireServer(Long id) {
        return repo.findById(id).orElseThrow(() -> new RuntimeException("服务器不存在"));
    }

    public List<Map<String, Object>> listFiles(Long id) {
        Server s = requireServer(id);
        List<Map<String, Object>> result = new ArrayList<>();
        try (SftpClient sftp = ssh.openSftp(s)) {
            String dir = sftpPath(s, logsDir(s));
            for (SftpClient.DirEntry e : sftp.readDir(dir)) {
                String name = e.getFilename();
                if (".".equals(name) || "..".equals(name) || e.getAttributes().isDirectory()) {
                    continue;
                }
                String lower = name.toLowerCase();
                if (!lower.contains("log") && !lower.endsWith(".txt") && !lower.endsWith(".gz")) {
                    continue;
                }
                Map<String, Object> m = new HashMap<>();
                m.put("name", name);
                m.put("size", e.getAttributes().getSize());
                long mtime = 0;
                try {
                    mtime = e.getAttributes().getModifyTime().toMillis();
                } catch (Exception ignored) {
                }
                m.put("mtime", mtime);
                result.add(m);
            }
            result.sort((a, b) -> ((String) b.get("name")).compareToIgnoreCase((String) a.get("name")));
        } catch (Exception e) {
            throw new RuntimeException("读取日志目录失败: " + e.getMessage());
        }
        return result;
    }

    public Map<String, Object> read(Long id, String file, int lines, String keyword) {
        Server s = requireServer(id);
        if (file == null || file.isEmpty()) {
            file = "latest.log";
        }
        if (file.contains("/") || file.contains("\\") || file.contains("..")) {
            throw new RuntimeException("非法文件名");
        }
        int maxLines = Math.min(Math.max(lines, 50), 5000);
        String path = sftpPath(s, logsDir(s) + (isWindows(s) ? "\\" : "/") + file);
        try (SftpClient sftp = ssh.openSftp(s)) {
            long size;
            try {
                size = sftp.stat(path).getSize();
            } catch (Exception e) {
                throw new RuntimeException("日志文件不存在: " + file);
            }
            long offset = Math.max(0, size - MAX_READ_BYTES);
            int len = (int) (size - offset);
            byte[] buf = new byte[len];
            int read = 0;
            try (SftpClient.CloseableHandle handle = sftp.open(path, SftpClient.OpenMode.Read)) {
                while (read < len) {
                    int n = sftp.read(handle, offset + read, buf, read, len - read);
                    if (n <= 0) {
                        break;
                    }
                    read += n;
                }
            }
            String text = new String(buf, 0, read, StandardCharsets.UTF_8);
            String[] all = text.split("\\r?\\n");
            List<String> matched = new ArrayList<>();
            String kw = keyword == null ? "" : keyword.trim().toLowerCase();
            for (String line : all) {
                if (kw.isEmpty() || line.toLowerCase().contains(kw)) {
                    matched.add(line);
                }
            }
            int start = Math.max(0, matched.size() - maxLines);
            StringBuilder sb = new StringBuilder();
            for (int i = start; i < matched.size(); i++) {
                sb.append(matched.get(i)).append('\n');
            }
            Map<String, Object> m = new HashMap<>();
            m.put("file", file);
            m.put("size", size);
            m.put("totalLines", all.length);
            m.put("matchedLines", matched.size());
            m.put("content", sb.toString());
            return m;
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("读取日志失败: " + e.getMessage());
        }
    }

    private boolean isWindows(Server s) {
        return "WINDOWS".equals(s.getOsType());
    }

    private String logsDir(Server s) {
        return isWindows(s)
                ? s.getInstanceDir().replace('/', '\\') + "\\logs"
                : s.getInstanceDir() + "/logs";
    }

    private String sftpPath(Server s, String path) {
        String p = path.replace('\\', '/');
        if (isWindows(s) && p.matches("^[a-zA-Z]:/.*")) {
            p = "/" + p;
        }
        return p;
    }
}
