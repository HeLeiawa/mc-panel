package com.mcpanel.service;

import com.mcpanel.entity.Server;
import com.mcpanel.repository.ServerRepository;
import com.mcpanel.ssh.ExecResult;
import com.mcpanel.ssh.SshConnectionManager;
import com.mcpanel.ssh.SshUtils;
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
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 远程服务器 Java 环境检测与一键安装（Windows: Microsoft OpenJDK 21 MSI 静默安装；Linux: 包管理器）。
 */
@Service
public class JavaInstallService {

    private static final String MS_JDK_MSI = "https://aka.ms/download-jdk/microsoft-jdk-21-windows-x64.msi";

    private final ServerRepository repo;
    private final SshConnectionManager ssh;
    private final TaskRegistry tasks;
    private final ExecutorService executor = Executors.newFixedThreadPool(2);
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(20))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    public JavaInstallService(ServerRepository repo, SshConnectionManager ssh, TaskRegistry tasks) {
        this.repo = repo;
        this.ssh = ssh;
        this.tasks = tasks;
    }

    public String install(Long serverId) {
        Server s = repo.findById(serverId).orElseThrow(() -> new RuntimeException("服务器不存在"));
        String taskId = newTaskId();
        RemoteTask task = new RemoteTask(taskId);
        tasks.put(task);
        executor.submit(() -> run(task, s));
        return taskId;
    }

    private void run(RemoteTask task, Server s) {
        try {
            ClientSession session = ssh.getSession(s);
            task.phase = "CHECK";
            task.message = "正在检测 Java 环境";
            ExecResult v = SshUtils.exec(session, "java -version 2>&1");
            String output = v.getOutput();
            if (output.contains("version")) {
                task.phase = "DONE";
                task.percent = 100;
                task.message = "已安装 Java：" + firstLine(output);
                return;
            }
            if ("WINDOWS".equals(s.getOsType())) {
                installWindows(task, session);
            } else {
                installLinux(task, session);
            }
            task.phase = "DONE";
            task.percent = 100;
            task.message = "Java 21 安装完成，可以启动服务器了";
        } catch (Exception e) {
            task.phase = "FAILED";
            task.error = e.getMessage();
        }
    }

    private void installWindows(RemoteTask task, ClientSession session) throws Exception {
        task.phase = "DOWNLOAD";
        task.message = "正在下载 Microsoft OpenJDK 21";
        Path msi = Files.createTempFile("mc-java-", ".msi");
        try {
            downloadWithProgress(MS_JDK_MSI, msi, task);
            task.phase = "UPLOAD";
            task.message = "正在上传安装包";
            task.percent = 0;
            try (SftpClient sftp = SftpClientFactory.instance().createSftpClient(session)) {
                try (OutputStream out = sftp.write("mcpanel-java-setup.msi");
                     InputStream in = Files.newInputStream(msi)) {
                    in.transferTo(out);
                }
            }
            task.phase = "INSTALL";
            task.message = "静默安装中（约 1-2 分钟），请勿关闭";
            ExecResult r = SshUtils.exec(session,
                    "msiexec /i \"%USERPROFILE%\\mcpanel-java-setup.msi\" /qn /norestart");
            SshUtils.exec(session, "del /q \"%USERPROFILE%\\mcpanel-java-setup.msi\"");
            if (!r.isSuccess() && r.getStderr().toLowerCase().contains("error")) {
                throw new RuntimeException("MSI 安装失败: " + r.getStderr().trim());
            }
        } finally {
            Files.deleteIfExists(msi);
        }
    }

    private void installLinux(RemoteTask task, ClientSession session) throws Exception {
        task.phase = "INSTALL";
        task.message = "通过包管理器安装 OpenJDK 21";
        ExecResult r;
        if (SshUtils.exec(session, "command -v apt-get").isSuccess()) {
            r = SshUtils.exec(session,
                    "(apt-get install -y openjdk-21-jre-headless 2>/dev/null || sudo apt-get install -y openjdk-21-jre-headless)");
        } else if (SshUtils.exec(session, "command -v dnf").isSuccess()) {
            r = SshUtils.exec(session,
                    "(dnf install -y java-21-openjdk 2>/dev/null || sudo dnf install -y java-21-openjdk)");
        } else if (SshUtils.exec(session, "command -v yum").isSuccess()) {
            r = SshUtils.exec(session,
                    "(yum install -y java-21-openjdk 2>/dev/null || sudo yum install -y java-21-openjdk)");
        } else {
            throw new RuntimeException("未识别到 apt/dnf/yum 包管理器，请在服务器上手动安装 Java 21");
        }
        if (!r.isSuccess()) {
            throw new RuntimeException("Java 安装失败: " + r.getOutput());
        }
    }

    private void downloadWithProgress(String url, Path dest, RemoteTask task) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .header("User-Agent", "MC-Panel/1.0")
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

    public Map<String, Object> progressMap(String taskId) {
        RemoteTask t = tasks.get(taskId);
        if (t == null) {
            throw new RuntimeException("任务不存在或已过期");
        }
        Map<String, Object> m = new HashMap<>();
        m.put("taskId", t.id);
        m.put("phase", t.phase);
        m.put("message", t.message);
        m.put("percent", t.percent);
        m.put("error", t.error);
        return m;
    }

    private String firstLine(String s) {
        for (String line : s.split("\n")) {
            if (!line.trim().isEmpty()) {
                return line.trim();
            }
        }
        return "";
    }

    private String newTaskId() {
        return "j" + Long.toString(System.currentTimeMillis(), 36) + (int) (Math.random() * 9000 + 1000);
    }
}
