package com.mcpanel.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mcpanel.entity.Server;
import com.mcpanel.repository.ServerRepository;
import com.mcpanel.ssh.SshConnectionManager;
import com.mcpanel.ssh.SshUtils;
import com.mcpanel.util.StartScriptBuilder;
import org.apache.sshd.client.session.ClientSession;
import org.apache.sshd.sftp.client.SftpClient;
import org.apache.sshd.sftp.client.SftpClientFactory;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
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

/**
 * 一键开服：异步下载服务端核心（官方源 / Minlight 镜像源）、SFTP 上传、初始化配置，全程可查进度。
 */
@Service
public class McProvisionService {

    private static final long VERSION_CACHE_MS = 30 * 60_000L;
    private static final String USER_AGENT = "MC-Panel/1.0 (mc-panel server manager; https://github.com/mc-panel)";

    private final ServerRepository repo;
    private final SshConnectionManager ssh;
    private final ObjectMapper mapper;
    private final TaskRegistry tasks;
    private final MinlightService minlight;
    private final ConsoleService consoleService;
    private final ExecutorService executor = Executors.newFixedThreadPool(3);
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(20))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();
    private final Map<String, List<String>> versionCache = new ConcurrentHashMap<>();
    private final Map<String, Long> cacheTime = new ConcurrentHashMap<>();

    public McProvisionService(ServerRepository repo, SshConnectionManager ssh, ObjectMapper mapper,
                              TaskRegistry tasks, MinlightService minlight, ConsoleService consoleService) {
        this.repo = repo;
        this.ssh = ssh;
        this.mapper = mapper;
        this.tasks = tasks;
        this.minlight = minlight;
        this.consoleService = consoleService;
    }

    /**
     * 切换服务端核心：停服 → 备份旧 jar → 下载新核心 → 替换 jar，世界与配置保留不动。
     */
    public String switchCore(Long serverId, String newCore, String newVersion) {
        Server s = repo.findById(serverId).orElseThrow(() -> new RuntimeException("服务器不存在"));
        String core = normalizeCore(newCore);
        if (newVersion == null || newVersion.isEmpty()) {
            throw new RuntimeException("请选择目标 MC 版本");
        }
        String taskId = newTaskId();
        RemoteTask task = new RemoteTask(taskId);
        tasks.put(task);
        executor.submit(() -> runSwitch(task, s, core, newVersion));
        return taskId;
    }

    private void runSwitch(RemoteTask task, Server s, String core, String version) {
        try {
            task.phase = "STOP";
            task.message = "正在停止当前服务器";
            try {
                consoleService.sendCommand(s, "stop");
            } catch (Exception ignored) {
            }
            Thread.sleep(4000);

            task.phase = "BACKUP";
            task.message = "备份旧服务端 jar";
            ClientSession session = ssh.getSession(s);
            String dir = sftpPath(s, s.getInstanceDir());
            String jarName = (s.getJarFile() == null || s.getJarFile().isEmpty()) ? "server.jar" : s.getJarFile();
            String backupName = jarName + ".bak-" + System.currentTimeMillis();
            if ("WINDOWS".equals(s.getOsType())) {
                SshUtils.exec(session, "copy /Y \"" + s.getInstanceDir() + "\\" + jarName + "\" \""
                        + s.getInstanceDir() + "\\" + backupName + "\"");
            } else {
                SshUtils.exec(session, "cp '" + s.getInstanceDir() + "/" + jarName + "' '"
                        + s.getInstanceDir() + "/" + backupName + "'");
            }

            task.phase = "DOWNLOAD";
            task.message = "正在下载新核心";
            String url = resolveDownload(core, version)[0];
            Path tmp = Files.createTempFile("mc-switch-", ".jar");
            try {
                downloadWithProgress(url, tmp, task);
                task.phase = "UPLOAD";
                task.message = "正在替换服务端核心";
                task.percent = 0;
                ensureDir(session, s);
                try (SftpClient sftp = SftpClientFactory.instance().createSftpClient(session)) {
                    uploadWithProgress(sftp, tmp, dir + "/" + jarName, task);
                }
            } finally {
                Files.deleteIfExists(tmp);
            }

            s.setCoreType(core);
            s.setVersion(version);
            repo.save(s);

            task.phase = "DONE";
            task.percent = 100;
            task.message = "核心已切换为 " + core + " " + version + "，请到控制台启动";
        } catch (Exception e) {
            task.phase = "FAILED";
            task.error = e.getMessage();
        }
    }

    public List<String> listVersions(String coreType, String source) {
        if ("MINLIGHT".equalsIgnoreCase(source)) {
            return minlight.gameVersions();
        }
        String core = normalizeCore(coreType);
        long now = System.currentTimeMillis();
        List<String> cached = versionCache.get(core);
        if (cached != null && now - cacheTime.getOrDefault(core, 0L) < VERSION_CACHE_MS) {
            return cached;
        }
        List<String> versions = fetchVersions(core);
        versionCache.put(core, versions);
        cacheTime.put(core, now);
        return versions;
    }

    public String startProvision(Long serverId, String coreType, String version, String source) {
        Server s = repo.findById(serverId).orElseThrow(() -> new RuntimeException("服务器不存在"));
        String core = normalizeCore(coreType);
        if (version == null || version.isEmpty()) {
            throw new RuntimeException("请选择 MC 版本");
        }
        s.setCoreType(core);
        s.setVersion(version);
        repo.save(s);

        String taskId = newTaskId();
        RemoteTask task = new RemoteTask(taskId);
        tasks.put(task);
        executor.submit(() -> runProvision(task, s, core, version, source));
        return taskId;
    }

    public RemoteTask progress(String taskId) {
        RemoteTask t = tasks.get(taskId);
        if (t == null) {
            throw new RuntimeException("任务不存在或已过期");
        }
        return t;
    }

    public Map<String, Object> progressMap(String taskId) {
        RemoteTask t = progress(taskId);
        Map<String, Object> m = new HashMap<>();
        m.put("taskId", t.id);
        m.put("phase", t.phase);
        m.put("message", t.message);
        m.put("percent", t.percent);
        m.put("downloaded", t.downloaded);
        m.put("total", t.total);
        m.put("error", t.error);
        return m;
    }

    private void runProvision(RemoteTask task, Server s, String core, String version, String source) {
        try {
            task.phase = "RESOLVE";
            task.message = "解析下载地址";
            String url;
            if ("MINLIGHT".equalsIgnoreCase(source)) {
                url = minlight.gameServerUrl(version);
            } else {
                url = resolveDownload(core, version)[0];
            }

            task.phase = "DOWNLOAD";
            task.message = "正在下载服务端核心";
            Path tmp = Files.createTempFile("mc-core-", ".jar");
            try {
                downloadWithProgress(url, tmp, task);
                task.percent = 0;

                task.phase = "UPLOAD";
                task.message = "正在上传到服务器";
                ClientSession session = ssh.getSession(s);
                ensureDir(session, s);
                try (SftpClient sftp = SftpClientFactory.instance().createSftpClient(session)) {
                    String dir = sftpPath(s, s.getInstanceDir());
                    String jarName = (s.getJarFile() == null || s.getJarFile().isEmpty()) ? "server.jar" : s.getJarFile();
                    uploadWithProgress(sftp, tmp, dir + "/" + jarName, task);
                    task.phase = "INIT";
                    task.message = "正在写入配置文件";
                    writeIfMissing(sftp, dir + "/eula.txt", "eula=true\n");
                    writeIfMissing(sftp, dir + "/server.properties", buildServerProperties(s));
                    writeIfMissing(sftp, dir + "/" + StartScriptBuilder.fileName(s), StartScriptBuilder.build(s));
                }
            } finally {
                Files.deleteIfExists(tmp);
            }
            task.phase = "DONE";
            task.percent = 100;
            task.message = "服务端部署完成，可到控制台启动";
        } catch (Exception e) {
            task.phase = "FAILED";
            task.error = e.getMessage();
        }
    }

    private String newTaskId() {
        return "t" + Long.toString(System.currentTimeMillis(), 36) + (int) (Math.random() * 9000 + 1000);
    }

    private String normalizeCore(String coreType) {
        String core = coreType == null ? "PAPER" : coreType.toUpperCase();
        if ("SPIGOT".equals(core) || "FORGE".equals(core)) {
            throw new RuntimeException("该核心暂不支持在线安装，请选 Paper / Vanilla / Fabric，或手动上传服务端");
        }
        return core;
    }

    private List<String> fetchVersions(String core) {
        try {
            switch (core) {
                case "FABRIC":
                    return fabricVersions();
                case "VANILLA":
                    return vanillaVersions();
                case "PAPER":
                default:
                    return paperVersions();
            }
        } catch (Exception e) {
            throw new RuntimeException("获取版本列表失败: " + e.getMessage());
        }
    }

    private List<String> vanillaVersions() throws Exception {
        JsonNode node = getJson("https://launchermeta.mojang.com/mc/game/version_manifest.json");
        List<String> list = new ArrayList<>();
        for (JsonNode v : node.get("versions")) {
            if ("release".equals(v.get("type").asText())) {
                list.add(v.get("id").asText());
            }
        }
        return list;
    }

    private List<String> paperVersions() throws Exception {
        JsonNode node = getJson("https://fill.papermc.io/v3/projects/paper");
        List<String> list = new ArrayList<>();
        JsonNode versions = node.get("versions");
        if (versions != null && versions.isObject()) {
            for (JsonNode arr : versions) {
                for (JsonNode v : arr) {
                    String ver = v.asText();
                    if (!ver.contains("-")) {
                        list.add(ver);
                    }
                }
            }
        }
        return list;
    }

    private List<String> fabricVersions() throws Exception {
        JsonNode node = getJson("https://meta.fabricmc.net/v2/versions/game");
        List<String> list = new ArrayList<>();
        for (JsonNode v : node) {
            if (v.get("stable").asBoolean()) {
                list.add(v.get("version").asText());
            }
        }
        return list;
    }

    private String[] resolveDownload(String core, String version) throws Exception {
        switch (core) {
            case "FABRIC": {
                JsonNode loaders = getJson("https://meta.fabricmc.net/v2/versions/loader/" + version);
                String loader = loaders.get(0).get("loader").get("version").asText();
                JsonNode installers = getJson("https://meta.fabricmc.net/v2/versions/installer");
                String installer = installers.get(0).get("version").asText();
                return new String[]{
                        "https://meta.fabricmc.net/v2/versions/loader/" + version + "/" + loader + "/" + installer + "/server/jar",
                        "server.jar"};
            }
            case "VANILLA": {
                JsonNode manifest = getJson("https://launchermeta.mojang.com/mc/game/version_manifest.json");
                String url = null;
                for (JsonNode v : manifest.get("versions")) {
                    if (version.equals(v.get("id").asText())) {
                        url = v.get("url").asText();
                        break;
                    }
                }
                if (url == null) {
                    throw new RuntimeException("找不到版本 " + version);
                }
                JsonNode vjson = getJson(url);
                return new String[]{vjson.get("downloads").get("server").get("url").asText(), "server.jar"};
            }
            case "PAPER":
            default: {
                JsonNode build = getJson("https://fill.papermc.io/v3/projects/paper/versions/" + version + "/builds/latest");
                JsonNode server = build.get("downloads").get("server:default");
                if (server == null) {
                    throw new RuntimeException("该版本无可用构建");
                }
                return new String[]{server.get("url").asText(), "server.jar"};
            }
        }
    }

    private JsonNode getJson(String url) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .header("User-Agent", USER_AGENT)
                .timeout(Duration.ofSeconds(30))
                .GET().build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() != 200) {
            throw new RuntimeException("HTTP " + resp.statusCode() + " from " + url);
        }
        return mapper.readTree(resp.body());
    }

    private void downloadWithProgress(String url, Path dest, RemoteTask task) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .header("User-Agent", USER_AGENT)
                .timeout(Duration.ofMinutes(30))
                .GET().build();
        HttpResponse<InputStream> resp = http.send(req, HttpResponse.BodyHandlers.ofInputStream());
        if (resp.statusCode() != 200) {
            throw new RuntimeException("下载失败 HTTP " + resp.statusCode());
        }
        long total = resp.headers().firstValueAsLong("Content-Length").orElse(-1);
        task.total = total;
        try (InputStream in = resp.body(); OutputStream out = Files.newOutputStream(dest)) {
            byte[] buf = new byte[16384];
            int n;
            long done = 0;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
                done += n;
                task.downloaded = done;
                if (total > 0) {
                    task.percent = (int) Math.min(100, done * 100 / total);
                }
            }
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

    /**
     * 用 SFTP 建目录，避免中文路径经 PowerShell 命令传递时编码错乱。
     */
    private void ensureDir(ClientSession session, Server s) throws Exception {
        if ("WINDOWS".equals(s.getOsType())) {
            try (SftpClient sftp = ssh.openSftp(s)) {
                try {
                    sftp.stat(sftpPath(s, s.getInstanceDir()));
                } catch (Exception e) {
                    sftp.mkdir(sftpPath(s, s.getInstanceDir()));
                }
            }
        } else {
            SshUtils.exec(session, "mkdir -p '" + s.getInstanceDir() + "'");
        }
    }

    private String sftpPath(Server s, String path) {
        String p = path.replace('\\', '/');
        if ("WINDOWS".equals(s.getOsType()) && p.matches("^[a-zA-Z]:/.*")) {
            p = "/" + p;
        }
        return p;
    }

    private void writeIfMissing(SftpClient sftp, String path, String content) throws Exception {
        try {
            sftp.stat(path);
        } catch (Exception e) {
            try (OutputStream out = sftp.write(path)) {
                out.write(content.getBytes(StandardCharsets.UTF_8));
            }
        }
    }

    private String buildServerProperties(Server s) {
        return "#Minecraft server properties\n"
                + "server-port=" + s.getGamePort() + "\n"
                + "motd=" + (s.getName() == null ? "Minecraft Server" : s.getName()) + "\n"
                + "enable-rcon=true\n"
                + "rcon.port=" + s.getRconPort() + "\n"
                + "rcon.password=" + s.getRconPassword() + "\n"
                + "online-mode=true\n"
                + "difficulty=easy\n"
                + "max-players=20\n"
                + "view-distance=10\n";
    }
}
