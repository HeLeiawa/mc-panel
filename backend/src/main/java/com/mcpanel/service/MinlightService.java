package com.mcpanel.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mcpanel.entity.Server;
import com.mcpanel.repository.ServerRepository;
import com.mcpanel.ssh.SshConnectionManager;
import com.mcpanel.ssh.SshUtils;
import org.apache.sshd.client.session.ClientSession;
import org.apache.sshd.sftp.client.SftpClient;
import org.apache.sshd.sftp.client.SftpClientFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Minlight 社区（www.minlight.top）对接：模组库（/library）、插件库（/plugins）与 MC 服务端本体的列表、下载、在线安装。
 * 模组库/插件库为服务端渲染页面，此处用 HTML 解析；游戏本体走官方 JSON API。
 */
@Service
public class MinlightService {

    private static final String BASE = "https://www.minlight.top";
    private static final Pattern MOD_CARD = Pattern.compile(
            "<article class=\"mod-card\">.*?<h3><a href=\"[^\"]*library/([^\"]+)\"[^>]*>([^<]+)</a></h3>", Pattern.DOTALL);
    private static final Pattern PLUGIN_CARD = Pattern.compile(
            "<article class=\"plugin-card\">.*?href=\"[^\"]*plugins/([^/]+)/([^\"]+)\".*?<h3>([^<]+)</h3>", Pattern.DOTALL);
    private static final Pattern LIB_DOWNLOAD = Pattern.compile("href=\"([^\"]*library/download/[^\"]+)\"");
    private static final Pattern PLUGIN_DOWNLOAD = Pattern.compile("class=\"version-download\" href=\"([^\"]+)\"");
    private static final Pattern JAR_NAME = Pattern.compile("([\\w.\\-]+\\.jar)");

    private final ServerRepository repo;
    private final SshConnectionManager ssh;
    private final ObjectMapper mapper;
    private final TaskRegistry tasks;
    private final String apiKey;
    private final ExecutorService executor = Executors.newFixedThreadPool(2);
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(20))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();
    private final Map<String, List<String>> gameVersionCache = new ConcurrentHashMap<>();
    private volatile long gameVersionCacheTime = 0;

    public MinlightService(ServerRepository repo, SshConnectionManager ssh, ObjectMapper mapper,
                           TaskRegistry tasks, @Value("${mcpanel.minlight.api-key}") String apiKey) {
        this.repo = repo;
        this.ssh = ssh;
        this.mapper = mapper;
        this.tasks = tasks;
        this.apiKey = apiKey;
    }

    public Map<String, Object> listLibrary() {
        try {
            String html = fetchHtml(BASE + "/library");
            List<Map<String, Object>> items = new ArrayList<>();
            Matcher m = MOD_CARD.matcher(html);
            while (m.find()) {
                Map<String, Object> it = new HashMap<>();
                it.put("slug", m.group(1));
                it.put("title", m.group(2).trim());
                it.put("type", "mod");
                items.add(it);
            }
            Map<String, Object> r = new HashMap<>();
            r.put("list", items);
            r.put("total", items.size());
            return r;
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("获取模组库失败: " + e.getMessage());
        }
    }

    public Map<String, Object> listPlugins() {
        try {
            String html = fetchHtml(BASE + "/plugins");
            List<Map<String, Object>> items = new ArrayList<>();
            Matcher m = PLUGIN_CARD.matcher(html);
            while (m.find()) {
                Map<String, Object> it = new HashMap<>();
                it.put("author", m.group(1));
                it.put("name", m.group(2));
                it.put("title", m.group(3).trim());
                it.put("type", "plugin");
                items.add(it);
            }
            Map<String, Object> r = new HashMap<>();
            r.put("list", items);
            r.put("total", items.size());
            return r;
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("获取插件库失败: " + e.getMessage());
        }
    }

    public String installLibrary(Long serverId, String slug) {
        try {
            String html = fetchHtml(BASE + "/library/" + slug);
            Matcher dm = LIB_DOWNLOAD.matcher(html);
            if (!dm.find()) {
                throw new RuntimeException("未找到该模组的下载链接");
            }
            String url = dm.group(1);
            String filename = extractJarName(html, slug);
            return installFile(serverId, url, filename, "mods", slug);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("安装模组失败: " + e.getMessage());
        }
    }

    public String installPlugin(Long serverId, String author, String name) {
        try {
            String html = fetchHtml(BASE + "/plugins/" + author + "/" + name);
            Matcher dm = PLUGIN_DOWNLOAD.matcher(html);
            if (!dm.find()) {
                throw new RuntimeException("未找到该插件的下载链接");
            }
            String url = dm.group(1);
            String filename = extractJarName(html, name);
            return installFile(serverId, url, filename, "plugins", name);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("安装插件失败: " + e.getMessage());
        }
    }

    private String installFile(Long serverId, String url, String filename, String subdir, String label) {
        Server s = repo.findById(serverId).orElseThrow(() -> new RuntimeException("服务器不存在"));
        String taskId = newTaskId();
        RemoteTask task = new RemoteTask(taskId);
        tasks.put(task);
        executor.submit(() -> {
            try {
                task.phase = "DOWNLOAD";
                task.message = "正在下载「" + label + "」";
                Path tmp = Files.createTempFile("ml-" + safe(label) + "-", ".jar");
                try {
                    download(url, tmp);
                    task.phase = "UPLOAD";
                    task.message = "正在上传到服务器";
                    task.percent = 0;
                    ClientSession session = ssh.getSession(s);
                    if ("WINDOWS".equals(s.getOsType())) {
                        // 用 SFTP 建目录，避免中文路径经命令传递时乱码
                        try (SftpClient sftp = SftpClientFactory.instance().createSftpClient(session)) {
                            String target = sftpPath(s, s.getInstanceDir() + "\\" + subdir);
                            try {
                                sftp.stat(target);
                            } catch (Exception e) {
                                sftp.mkdir(target);
                            }
                        }
                    } else {
                        SshUtils.exec(session, "mkdir -p '" + s.getInstanceDir() + "/" + subdir + "'");
                    }
                    String dir = sftpPath(s, s.getInstanceDir() + "/" + subdir);
                    try (SftpClient sftp = SftpClientFactory.instance().createSftpClient(session)) {
                        uploadWithProgress(sftp, tmp, dir + "/" + filename, task);
                    }
                } finally {
                    Files.deleteIfExists(tmp);
                }
                task.phase = "DONE";
                task.percent = 100;
                task.message = "安装完成，重启服务器后生效";
            } catch (Exception e) {
                task.phase = "FAILED";
                task.error = e.getMessage();
            }
        });
        return taskId;
    }

    /**
     * MC 服务端本体版本列表（官方 API，仅正式版）。
     */
    public List<String> gameVersions() {
        long now = System.currentTimeMillis();
        List<String> cached = gameVersionCache.get("all");
        if (cached != null && now - gameVersionCacheTime < 30 * 60_000L) {
            return cached;
        }
        try {
            JsonNode node = getJson(BASE + "/api/v1/game/versions");
            List<String> list = new ArrayList<>();
            for (JsonNode v : node.get("data")) {
                if ("release".equals(v.get("type").asText())) {
                    list.add(v.get("id").asText());
                }
            }
            if (list.isEmpty()) {
                throw new RuntimeException("Minlight 返回空版本列表");
            }
            gameVersionCache.put("all", list);
            gameVersionCacheTime = now;
            return list;
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("获取 Minlight 游戏版本失败: " + e.getMessage());
        }
    }

    public String gameServerUrl(String version) {
        return BASE + "/game/download/" + version + "/server";
    }

    private JsonNode getJson(String url) throws Exception {
        String body = fetchHtml(url);
        return mapper.readTree(body);
    }

    private String fetchHtml(String url) throws Exception {
        requireApiKey();
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .header("Authorization", "Bearer " + apiKey)
                .header("User-Agent", "MC-Panel/1.0")
                .timeout(Duration.ofSeconds(30))
                .GET().build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() != 200) {
            throw new RuntimeException("Minlight HTTP " + resp.statusCode());
        }
        return resp.body();
    }

    private void requireApiKey() {
        if (apiKey == null || apiKey.trim().isEmpty()) {
            throw new RuntimeException("未配置 Minlight API Key（环境变量 MC_PANEL_MINLIGHT_KEY），模组库/插件库/游戏本体下载功能不可用");
        }
    }

    private String extractJarName(String html, String fallback) {
        Matcher m = JAR_NAME.matcher(html);
        if (m.find()) {
            return m.group(1);
        }
        return sanitizeFilename(fallback) + ".jar";
    }

    private void download(String url, Path dest) throws Exception {
        requireApiKey();
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .header("Authorization", "Bearer " + apiKey)
                .header("User-Agent", "MC-Panel/1.0")
                .timeout(Duration.ofMinutes(15))
                .GET().build();
        HttpResponse<InputStream> resp = http.send(req, HttpResponse.BodyHandlers.ofInputStream());
        if (resp.statusCode() != 200) {
            throw new RuntimeException("下载失败 HTTP " + resp.statusCode());
        }
        try (InputStream in = resp.body(); OutputStream out = Files.newOutputStream(dest)) {
            in.transferTo(out);
        }
    }

    private void uploadWithProgress(SftpClient sftp, Path local, String remote, RemoteTask task) throws Exception {
        long total = Files.size(local);
        task.total = total;
        try (InputStream in = Files.newInputStream(local); OutputStream out = sftp.write(remote)) {
            byte[] buf = new byte[16384];
            int n;
            long done = 0;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
                done += n;
                task.downloaded = done;
                task.percent = (int) Math.min(100, done * 100 / total);
            }
        }
    }

    private String sftpPath(Server s, String path) {
        String p = path.replace('\\', '/');
        if ("WINDOWS".equals(s.getOsType()) && p.matches("^[a-zA-Z]:/.*")) {
            p = "/" + p;
        }
        return p;
    }

    private String sanitizeFilename(String title) {
        String cleaned = title.replaceAll("[\\\\/:*?\"<>|\\s]+", "_");
        if (cleaned.length() > 60) {
            cleaned = cleaned.substring(0, 60);
        }
        return cleaned;
    }

    private String safe(String label) {
        return label.replaceAll("[^a-zA-Z0-9\\-_]", "").substring(0, Math.min(20, label.replaceAll("[^a-zA-Z0-9\\-_]", "").length()));
    }

    private String newTaskId() {
        return "t" + Long.toString(System.currentTimeMillis(), 36) + (int) (Math.random() * 9000 + 1000);
    }
}
