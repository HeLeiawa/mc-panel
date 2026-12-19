package com.mcpanel.service;

import com.mcpanel.entity.Server;
import com.mcpanel.repository.ServerRepository;
import com.mcpanel.security.CryptoUtil;
import com.mcpanel.ssh.ExecResult;
import com.mcpanel.ssh.SshConnectionManager;
import com.mcpanel.ssh.SshUtils;
import com.mcpanel.util.StartScriptBuilder;
import org.apache.sshd.client.session.ClientSession;
import org.apache.sshd.sftp.client.SftpClient;
import org.apache.sshd.sftp.client.SftpClientFactory;
import org.springframework.stereotype.Service;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class ServerService {

    private static final long PROBE_TTL_MS = 15000;
    private static final long PLAYERS_TTL_MS = 120000;

    private final ServerRepository repo;
    private final SshConnectionManager ssh;
    private final CryptoUtil crypto;
    private final ConsoleService consoleService;
    private final Map<Long, Probe> probeCache = new ConcurrentHashMap<>();
    private final Map<Long, Integer> probeFails = new ConcurrentHashMap<>();
    private final Map<Long, Object> probeLocks = new ConcurrentHashMap<>();
    private final java.util.Set<Long> playersRefreshing = ConcurrentHashMap.newKeySet();
    private final java.util.concurrent.ExecutorService playersExecutor =
            java.util.concurrent.Executors.newFixedThreadPool(2);

    public ServerService(ServerRepository repo, SshConnectionManager ssh, CryptoUtil crypto, ConsoleService consoleService) {
        this.repo = repo;
        this.ssh = ssh;
        this.crypto = crypto;
        this.consoleService = consoleService;
    }

    /**
     * 一次远程调用拿到的探测结果，缓存 5 秒。
     */
    static class Probe {
        long time;
        boolean sshOk;
        /** OK 正常 / UNSTABLE 偶发失败（沿用上次状态）/ DOWN 连续失败 */
        String sshState = "OK";
        boolean running;
        String javaVersion = "";
        String javaPath = "";
        String homeDir = "";
        List<String> players = new ArrayList<>();
        long playersTime;
        Exception lastError;
    }

    public List<Server> list() {
        List<Server> servers = repo.findAll();
        servers.forEach(s -> s.setSecretEnc(null));
        return servers;
    }

    public Server get(Long id) {
        Server s = repo.findById(id).orElseThrow(() -> new RuntimeException("服务器不存在"));
        s.setSecretEnc(null);
        return s;
    }

    /**
     * 内部使用：保留加密凭据，供 SSH 重连等场景使用。
     */
    public Server getRaw(Long id) {
        return repo.findById(id).orElseThrow(() -> new RuntimeException("服务器不存在"));
    }

    public Server create(Server s) {
        if (s.getSecret() != null && !s.getSecret().isEmpty()) {
            s.setSecretEnc(crypto.encrypt(s.getSecret()));
        }
        s.setId(null);
        s.setSecret(null);
        s.setCreatedAt(LocalDateTime.now());
        s.setUpdatedAt(LocalDateTime.now());
        Server saved = repo.save(s);
        saved.setSecretEnc(null);
        return saved;
    }

    public Server update(Long id, Server s) {
        Server old = repo.findById(id).orElseThrow(() -> new RuntimeException("服务器不存在"));
        s.setId(id);
        s.setCreatedAt(old.getCreatedAt());
        s.setJavaPath(old.getJavaPath());
        if (s.getSecret() != null && !s.getSecret().isEmpty()) {
            s.setSecretEnc(crypto.encrypt(s.getSecret()));
        } else {
            s.setSecretEnc(old.getSecretEnc());
        }
        s.setSecret(null);
        s.setUpdatedAt(LocalDateTime.now());
        ssh.close(id);
        probeCache.remove(id);
        Server saved = repo.save(s);
        saved.setSecretEnc(null);
        return saved;
    }

    public void delete(Long id) {
        ssh.close(id);
        probeCache.remove(id);
        repo.deleteById(id);
    }

    public Map<String, Object> testConnection(Long id) {
        Server s = repo.findById(id).orElseThrow(() -> new RuntimeException("服务器不存在"));
        Probe p = doProbe(s);
        probeCache.put(id, p);
        persistJavaPath(s, p);
        if (!p.sshOk) {
            throw new RuntimeException(classifySshError(s, p.lastError));
        }
        Map<String, Object> m = new HashMap<>();
        m.put("ok", true);
        m.put("javaVersion", p.javaVersion);
        m.put("running", p.running);
        m.put("output", p.javaVersion.isEmpty() ? "SSH 连接正常（未检测到 Java）" : "SSH 连接正常，Java " + p.javaVersion);
        return m;
    }

    public Map<String, Object> status(Long id) {
        Server s = repo.findById(id).orElseThrow(() -> new RuntimeException("服务器不存在"));
        Probe p = probeCache.get(id);
        if (p == null || System.currentTimeMillis() - p.time > PROBE_TTL_MS) {
            p = doProbe(s);
            probeCache.put(id, p);
            persistJavaPath(s, p);
        }
        Map<String, Object> m = new HashMap<>();
        m.put("sshOk", p.sshOk);
        m.put("sshState", p.sshState);
        m.put("javaVersion", p.javaVersion);
        m.put("homeDir", p.homeDir);
        m.put("running", p.running);
        m.put("name", s.getName());
        m.put("host", s.getHost());
        m.put("port", s.getGamePort());
        m.put("version", s.getVersion());
        m.put("coreType", s.getCoreType());
        final Probe fp = p;
        List<String> players = p.players;
        if (p.running && System.currentTimeMillis() - p.playersTime > PLAYERS_TTL_MS
                && playersRefreshing.add(id)) {
            playersExecutor.submit(() -> {
                try {
                    List<String> fresh = listPlayers(s);
                    // RCON 偶发失败时保留上一次结果，避免在线列表突然清空
                    if (fresh != null) {
                        fp.players = fresh;
                    }
                    fp.playersTime = System.currentTimeMillis();
                } finally {
                    playersRefreshing.remove(id);
                }
            });
        }
        m.put("players", players);
        m.put("online", players.size());
        return m;
    }

    private void persistJavaPath(Server s, Probe p) {
        if (p.javaPath != null && !p.javaPath.isEmpty() && !p.javaPath.equals(s.getJavaPath())) {
            s.setJavaPath(p.javaPath);
            repo.save(s);
        }
    }

    private Probe doProbe(Server s) {
        synchronized (probeLocks.computeIfAbsent(s.getId(), k -> new Object())) {
            // 并发请求时复用刚探测完的结果，避免同一服务器被重复探测
            Probe recent = probeCache.get(s.getId());
            if (recent != null && System.currentTimeMillis() - recent.time < 1500) {
                return recent;
            }
            Probe p = new Probe();
            p.time = System.currentTimeMillis();
            try {
                ClientSession session = ssh.getSession(s);
                ExecResult r = SshUtils.exec(session, probeCommand(s));
                p.sshOk = true;
                p.sshState = "OK";
                parseProbe(p, r.getOutput());
                probeFails.remove(s.getId());
            } catch (Exception e) {
                p.sshOk = false;
                p.lastError = e;
                int fails = probeFails.merge(s.getId(), 1, Integer::sum);
                Probe old = probeCache.get(s.getId());
                if (old != null) {
                    p.running = old.running;
                    p.javaVersion = old.javaVersion;
                    p.javaPath = old.javaPath;
                    p.homeDir = old.homeDir;
                    p.players = old.players;
                    p.playersTime = old.playersTime;
                    // 偶发失败沿用上次状态，连续 3 次才判定不通，避免链路抖动误报
                    if (fails < 3) {
                        p.sshOk = old.sshOk;
                        p.sshState = "UNSTABLE";
                    } else {
                        p.sshState = "DOWN";
                    }
                } else {
                    // 没有历史状态时先标"波动"，避免首次抖动就红
                    p.sshState = fails < 2 ? "UNSTABLE" : "DOWN";
                }
            }
            return p;
        }
    }

    /**
     * 有缓存的 javaPath 时走纯 cmd 快路径（百毫秒级），否则用 PowerShell 扫一次并持久化。
     */
    private String probeCommand(Server s) {
        String jar = (s.getJarFile() == null || s.getJarFile().isEmpty()) ? "server.jar" : s.getJarFile();
        if ("WINDOWS".equals(s.getOsType())) {
            String jp = s.getJavaPath();
            if (jp != null && !jp.isEmpty()) {
                return "echo H=%USERPROFILE% & \"" + jp + "\" -version 2>&1 & tasklist /FI \"IMAGENAME eq java.exe\" /FO CSV /NH";
            }
            return "powershell -NoProfile -Command \"$j=(Get-Command java -ErrorAction SilentlyContinue).Source; "
                    + "if(-not $j){$j=(Get-ChildItem 'C:\\Program Files\\Microsoft\\jdk-*\\bin\\java.exe',"
                    + "'C:\\Program Files\\Eclipse Adoptium\\jdk-*\\bin\\java.exe',"
                    + "'C:\\Program Files\\Java\\jdk*\\bin\\java.exe' -ErrorAction SilentlyContinue|Select-Object -First 1).FullName}; "
                    + "Write-Output ('H='+$env:USERPROFILE); Write-Output ('JP='+$j); "
                    + "if($j){Write-Output ('J='+(& $j -version 2>&1|Select-Object -First 1))}; "
                    + "$p=Get-Process java -ErrorAction SilentlyContinue|Select-Object -First 1; if($p){Write-Output ('P='+$p.Id)}\"";
        }
        return "echo H=$HOME; java -version 2>&1 | head -1; pgrep -f \"" + jar + "\" | head -1";
    }

    private void parseProbe(Probe p, String out) {
        for (String raw : out.split("\\r?\\n")) {
            String line = raw.trim();
            if (line.isEmpty()) {
                continue;
            }
            if (line.startsWith("H=")) {
                p.homeDir = line.substring(2).trim();
                continue;
            }
            if (line.startsWith("JP=")) {
                p.javaPath = line.substring(3).trim();
                continue;
            }
            if (line.startsWith("J=")) {
                String v = extractVersion(line.substring(2));
                if (!v.isEmpty()) {
                    p.javaVersion = v;
                }
                continue;
            }
            if (line.startsWith("P=")) {
                if (!line.substring(2).trim().isEmpty()) {
                    p.running = true;
                }
                continue;
            }
            String v = extractVersion(line);
            if (!v.isEmpty()) {
                if (p.javaVersion.isEmpty()) {
                    p.javaVersion = v;
                }
                continue;
            }
            if (line.toLowerCase().contains("java.exe")) {
                p.running = true;
            } else if (line.matches("^\\d+$")) {
                p.running = true;
            }
        }
    }

    private String extractVersion(String line) {
        int i = line.indexOf("version \"");
        if (i >= 0) {
            String rest = line.substring(i + "version \"".length());
            int j = rest.indexOf('"');
            if (j > 0) {
                return rest.substring(0, j);
            }
        }
        return "";
    }

    public void start(Long id) {
        Server s = repo.findById(id).orElseThrow(() -> new RuntimeException("服务器不存在"));
        try {
            ClientSession session = ssh.getSession(s);
            // 目录里已有用户自己的启动脚本时直接执行，不重新部署
            String launcher = "WINDOWS".equals(s.getOsType()) ? findLauncher(s) : null;
            if (launcher != null) {
                startExistingLauncher(s, launcher);
                return;
            }
            syncStartScript(session, s);
            ExecResult r = SshUtils.exec(session, startCommand(s));
            if (r.getStderr().contains("JAVA_NOT_FOUND")) {
                throw new RuntimeException("服务器未安装 Java（需 21+），请在详情页一键安装 Java 或手动安装后重试");
            }
            if (!r.isSuccess() && !r.getStderr().trim().isEmpty()) {
                throw new RuntimeException(r.getStderr().trim());
            }
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("启动失败: " + e.getMessage());
        } finally {
            probeCache.remove(id);
        }
    }

    /**
     * 查找用户已有的启动脚本（bat/cmd），找到就直接执行它。
     */
    private String findLauncher(Server s) {
        String dir = s.getInstanceDir().replace('/', '\\');
        String[] names = {"start.bat", "启动.bat", "开服.bat", "启动服务器.bat", "run.bat", "server.bat",
                "start.cmd", "开服.cmd", "启动.cmd"};
        try (SftpClient sftp = ssh.openSftp(s)) {
            for (String n : names) {
                try {
                    sftp.stat(sftpPath(s, dir + "\\" + n));
                    return n;
                } catch (Exception ignored) {
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private void startExistingLauncher(Server s, String launcherName) throws Exception {
        String dir = "C:\\ProgramData\\mc-panel";
        String ps1 = dir + "\\launcher-" + s.getId() + ".ps1";
        SshUtils.exec(ssh.getSession(s), "cmd /c if not exist \"" + dir + "\" mkdir \"" + dir + "\"");
        try (SftpClient sftp = ssh.openSftp(s)) {
            try (OutputStream out = sftp.write(sftpPath(s, ps1))) {
                out.write(("\uFEFF" + buildLauncherScript(s, launcherName)).getBytes(StandardCharsets.UTF_8));
            }
        }
        String cmd = "powershell -NoProfile -NonInteractive -ExecutionPolicy Bypass -File \"" + ps1 + "\"";
        ExecResult r = SshUtils.exec(ssh.getSession(s), cmd);
        if (!r.getOutput().contains("STARTED")) {
            String err = r.getStderr().trim();
            throw new RuntimeException("执行 " + launcherName + " 失败" + (err.isEmpty() ? "" : ": " + err));
        }
    }

    /**
     * 实例目录内嵌进脚本（不通过参数传递），避免中文参数经 cmd 传递时乱码。
     */
    private String buildLauncherScript(Server s, String launcherName) {
        String dir = s.getInstanceDir().replace('/', '\\');
        return "$ErrorActionPreference = 'Stop'\r\n"
                + "$dir = '" + dir + "'\r\n"
                + "$bat = Join-Path $dir '" + launcherName + "'\r\n"
                + "$cmd = 'cmd /c cd /d \"' + $dir + '\" && \"' + $bat + '\"'\r\n"
                + "Invoke-CimMethod -ClassName Win32_Process -MethodName Create -Arguments @{ CommandLine = $cmd } | Out-Null\r\n"
                + "Write-Host 'STARTED'\r\n";
    }

    public void stop(Long id) {
        Server s = repo.findById(id).orElseThrow(() -> new RuntimeException("服务器不存在"));
        try {
            consoleService.sendCommand(s, "stop");
        } catch (Exception e) {
            kill(id);
        } finally {
            probeCache.remove(id);
        }
    }

    public void restart(Long id) {
        stop(id);
        try {
            Thread.sleep(2000);
        } catch (InterruptedException ignored) {
        }
        start(id);
    }

    public void kill(Long id) {
        Server s = repo.findById(id).orElseThrow(() -> new RuntimeException("服务器不存在"));
        try {
            ClientSession session = ssh.getSession(s);
            String cmd;
            if ("WINDOWS".equals(s.getOsType())) {
                cmd = "taskkill /F /IM java.exe";
            } else {
                cmd = "pkill -9 -f \"" + s.getJarFile() + "\"";
            }
            SshUtils.exec(session, cmd);
        } catch (Exception e) {
            throw new RuntimeException("停止失败: " + e.getMessage());
        } finally {
            probeCache.remove(id);
        }
    }

    public boolean isRunning(Server s) {
        Probe p = probeCache.get(s.getId());
        if (p != null && System.currentTimeMillis() - p.time <= PROBE_TTL_MS) {
            return p.running;
        }
        return doProbe(s).running;
    }

    private List<String> listPlayers(Server s) {
        try {
            String output = consoleService.sendCommand(s, "list");
            if (output == null) {
                return null;
            }
            List<String> players = new ArrayList<>();
            int idx = output.indexOf("online:");
            if (idx >= 0) {
                String names = output.substring(idx + "online:".length()).trim();
                for (String name : names.split(",")) {
                    String n = name.trim();
                    if (!n.isEmpty()) {
                        players.add(n);
                    }
                }
            }
            return players;
        } catch (Exception e) {
            // 返回 null 表示查询失败，调用方保留上一次的在线列表
            return null;
        }
    }

    private String startCommand(Server s) {
        if ("WINDOWS".equals(s.getOsType())) {
            return "powershell -NoProfile -ExecutionPolicy Bypass -File \"" + panelPs1(s) + "\"";
        }
        return "screen -dmS mc-" + s.getId() + " bash '" + s.getInstanceDir() + "/start.sh'";
    }

    /**
     * 辅助脚本统一放英文目录，避免实例目录含中文时 SSH exec → cmd 的编码乱码。
     */
    private String panelPs1(Server s) {
        return "C:\\ProgramData\\mc-panel\\start-" + s.getId() + ".ps1";
    }

    private void syncStartScript(ClientSession session, Server s) throws Exception {
        if ("WINDOWS".equals(s.getOsType())) {
            String dir = "C:\\ProgramData\\mc-panel";
            SshUtils.exec(session, "cmd /c if not exist \"" + dir + "\" mkdir \"" + dir + "\"");
            try (SftpClient sftp = ssh.openSftp(s)) {
                try (OutputStream out = sftp.write(sftpPath(s, panelPs1(s)))) {
                    // UTF-8 BOM：PowerShell 才会按 UTF-8 读取脚本里的中文路径
                    out.write(("\uFEFF" + StartScriptBuilder.build(s)).getBytes(StandardCharsets.UTF_8));
                }
            }
            return;
        }
        try (SftpClient sftp = ssh.openSftp(s)) {
            String dir = sftpPath(s, s.getInstanceDir());
            String path = dir + "/" + StartScriptBuilder.fileName(s);
            try (OutputStream out = sftp.write(path)) {
                out.write(StartScriptBuilder.build(s).getBytes(StandardCharsets.UTF_8));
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

    private String classifySshError(Server s, Exception e) {
        String msg = e == null ? "" : String.valueOf(e.getMessage());
        String lower = msg.toLowerCase();
        if (lower.contains("authentication") || lower.contains("auth fail")
                || lower.contains("no more authentication") || lower.contains("bad credentials")) {
            return "认证失败：用户名或密码/私钥不正确";
        }
        if (lower.contains("connection refused") || lower.contains("connection reset")
                || lower.contains("拒绝连接") || lower.contains("连接被拒")) {
            return "连接被拒绝：端口 " + s.getSshPort() + " 可能未开放 SSH 服务，或防火墙拦截";
        }
        if (lower.contains("timed out") || lower.contains("timeout") || lower.contains("超时")) {
            return "连接超时：请检查 IP 地址与网络/防火墙";
        }
        if (lower.contains("指定的网络名") || lower.contains("network name") || lower.contains("netname")
                || lower.contains("unreachable")) {
            return "连接被服务器中断：端口 " + s.getSshPort() + " 上可能不是 SSH 服务（如误填了 RDP 端口 3389），"
                    + "或服务器未安装/未启动 OpenSSH。Windows OpenSSH 默认端口是 22";
        }
        if (lower.contains("unknown host") || lower.contains("no such host")) {
            return "无法解析主机名，请确认 IP 或域名是否正确";
        }
        return "连接失败：" + msg;
    }
}
