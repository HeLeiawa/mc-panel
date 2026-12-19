package com.mcpanel.service;

import com.mcpanel.entity.Server;
import com.mcpanel.repository.ServerRepository;
import com.mcpanel.ssh.SshConnectionManager;
import org.apache.sshd.sftp.client.SftpClient;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 实例目录巡检：识别目录里是否已有现成的 MC 服务端，并同步 RCON 配置。
 * 判断尽量复用一次 readDir 的结果，减少 SFTP 往返（慢链路下每次往返几百毫秒）。
 */
@Service
public class ServerInspectService {

    private static final Pattern PAPER = Pattern.compile("(?i)(?:loading paper|running paper)[^\\n]{0,40}?(\\d+\\.\\d+(?:\\.\\d+)?)");
    private static final Pattern PURPUR = Pattern.compile("(?i)purpur[^\\n]{0,40}?(\\d+\\.\\d+(?:\\.\\d+)?)");
    private static final Pattern FABRIC = Pattern.compile("(?i)fabric[^\\n]{0,60}?(\\d+\\.\\d+(?:\\.\\d+)?)");
    private static final Pattern FORGE = Pattern.compile("(?i)(?:minecraftforge|forge mod loader)[^\\n]{0,60}?(\\d+\\.\\d+(?:\\.\\d+)?)");
    private static final Pattern VANILLA = Pattern.compile("(?i)starting minecraft server version\\s+(\\d+\\.\\d+(?:\\.\\d+)?)");

    private final ServerRepository repo;
    private final SshConnectionManager ssh;

    public ServerInspectService(ServerRepository repo, SshConnectionManager ssh) {
        this.repo = repo;
        this.ssh = ssh;
    }

    public Map<String, Object> inspect(Long id) {
        Server s = repo.findById(id).orElseThrow(() -> new RuntimeException("服务器不存在"));
        Map<String, Object> m = new HashMap<>();
        m.put("dir", s.getInstanceDir());
        m.put("deployed", false);
        m.put("dirExists", false);

        if (s.getInstanceDir() == null || s.getInstanceDir().trim().isEmpty()) {
            m.put("error", "实例目录未填写");
            return m;
        }

        boolean changed = false;
        try (SftpClient sftp = ssh.openSftp(s)) {
            String dir = sftpPath(s, s.getInstanceDir());
            String sep = isWindows(s) ? "\\" : "/";

            List<SftpClient.DirEntry> entries = new ArrayList<>();
            try {
                for (SftpClient.DirEntry e : sftp.readDir(dir)) {
                    entries.add(e);
                }
            } catch (Exception e) {
                m.put("error", "目录不存在或无权访问: " + s.getInstanceDir());
                return m;
            }
            m.put("dirExists", true);

            List<String> names = new ArrayList<>();
            Set<String> dirs = new HashSet<>();
            List<String> jars = new ArrayList<>();
            for (SftpClient.DirEntry e : entries) {
                String name = e.getFilename();
                if (".".equals(name) || "..".equals(name)) {
                    continue;
                }
                names.add(name);
                if (e.getAttributes().isDirectory()) {
                    dirs.add(name);
                } else if (name.toLowerCase().endsWith(".jar") && !name.toLowerCase().contains(".bak")) {
                    jars.add(name);
                }
            }
            m.put("files", names.size());
            m.put("jars", jars);

            boolean hasServerProps = names.contains("server.properties");
            m.put("hasServerProperties", hasServerProps);
            m.put("hasEula", names.contains("eula.txt"));
            m.put("hasWorld", names.contains("world"));

            int pluginCount = dirs.contains("plugins") ? countEntries(sftp, dir + sep + "plugins") : 0;
            int modCount = dirs.contains("mods") ? countEntries(sftp, dir + sep + "mods") : 0;
            m.put("pluginCount", pluginCount);
            m.put("modCount", modCount);

            String jarName = pickJar(jars);
            m.put("jarFile", jarName);

            // 读 server.properties：同步 RCON 凭据（面板里存的经常和实际不一致，导致命令发不出去）
            String propsText = hasServerProps ? readHead(sftp, sftpPath(s, dir + sep + "server.properties"), 8 * 1024) : null;
            if (propsText != null) {
                m.put("enableRcon", "true".equalsIgnoreCase(prop(propsText, "enable-rcon")));
                String pass = prop(propsText, "rcon.password");
                String portStr = prop(propsText, "rcon.port");
                if (pass != null && !pass.isEmpty() && !pass.equals(s.getRconPassword())) {
                    s.setRconPassword(pass);
                    changed = true;
                    m.put("rconSynced", true);
                }
                if (portStr != null) {
                    try {
                        int p = Integer.parseInt(portStr.trim());
                        if (p != s.getRconPort()) {
                            s.setRconPort(p);
                            changed = true;
                        }
                    } catch (NumberFormatException ignored) {
                    }
                }
            }

            // 核心识别：日志 > 目录特征 > jar 文件名
            String evidence = null;
            String head = null;
            for (String rel : new String[]{"logs/latest.log", "logs/console.log"}) {
                String p = dir + sep + rel.replace("/", sep);
                head = readHead(sftp, sftpPath(s, p), 8 * 1024);
                if (head != null && !head.isEmpty()) {
                    break;
                }
            }
            if (head != null && !head.isEmpty()) {
                String[] detected = detectFromLog(head);
                if (detected[0] != null) {
                    m.put("core", detected[0]);
                    m.put("version", detected[1]);
                    evidence = "日志识别";
                }
            }
            if (!m.containsKey("core")) {
                String[] byFiles = detectByNames(sftp, s, names, dirs, jarName);
                if (byFiles[0] != null) {
                    m.put("core", byFiles[0]);
                    evidence = "目录特征识别";
                }
            }
            if (evidence != null) {
                m.put("evidence", evidence);
            }

            m.put("coreLabel", coreLabel((String) m.get("core")));
            boolean deployed = jarName != null
                    && (hasServerProps || names.contains("eula.txt") || names.contains("world"));
            m.put("deployed", deployed);

            if (deployed && m.get("core") != null) {
                String core = (String) m.get("core");
                String ver = (String) m.get("version");
                if (!core.equalsIgnoreCase(s.getCoreType() == null ? "" : s.getCoreType())) {
                    s.setCoreType(core);
                    changed = true;
                }
                if (ver != null && !ver.isEmpty() && !ver.equals(s.getVersion())) {
                    s.setVersion(ver);
                    changed = true;
                }
                if (jarName != null && !jarName.equals(s.getJarFile())) {
                    s.setJarFile(jarName);
                    changed = true;
                }
            }
            m.put("launcher", findLauncher(names));
        } catch (Exception e) {
            m.put("error", "巡检失败: " + e.getMessage());
        }
        if (changed) {
            try {
                repo.save(s);
            } catch (Exception ignored) {
            }
        }
        return m;
    }

    private String findLauncher(List<String> names) {
        String[] candidates = {"start.bat", "启动.bat", "开服.bat", "启动服务器.bat", "run.bat", "server.bat",
                "start.cmd", "开服.cmd", "启动.cmd"};
        for (String c : candidates) {
            if (names.contains(c)) {
                return c;
            }
        }
        return null;
    }

    private boolean isWindows(Server s) {
        return "WINDOWS".equals(s.getOsType());
    }

    private String sftpPath(Server s, String path) {
        String p = path.replace('\\', '/');
        if (isWindows(s) && p.matches("^[a-zA-Z]:/.*")) {
            p = "/" + p;
        }
        return p;
    }

    private int countEntries(SftpClient sftp, String path) {
        try {
            int n = 0;
            for (SftpClient.DirEntry e : sftp.readDir(path)) {
                String name = e.getFilename();
                if (!".".equals(name) && !"..".equals(name)) {
                    n++;
                }
            }
            return n;
        } catch (Exception e) {
            return 0;
        }
    }

    private String pickJar(List<String> jars) {
        if (jars.isEmpty()) {
            return null;
        }
        String[] prefer = {"server.jar", "paper.jar", "purpur.jar", "spigot.jar", "fabric-server-launch.jar"};
        for (String p : prefer) {
            for (String j : jars) {
                if (j.equalsIgnoreCase(p)) {
                    return j;
                }
            }
        }
        for (String j : jars) {
            String low = j.toLowerCase();
            if (low.contains("forge") || low.contains("fabric") || low.contains("paper") || low.contains("server")) {
                return j;
            }
        }
        return jars.get(0);
    }

    private String readHead(SftpClient sftp, String path, int maxBytes) {
        try {
            long size = sftp.stat(path).getSize();
            if (size <= 0) {
                return null;
            }
            int len = (int) Math.min(size, maxBytes);
            byte[] buf = new byte[len];
            int pos = 0;
            try (SftpClient.CloseableHandle h = sftp.open(path, SftpClient.OpenMode.Read)) {
                while (pos < len) {
                    int n = sftp.read(h, pos, buf, pos, len - pos);
                    if (n <= 0) {
                        break;
                    }
                    pos += n;
                }
            }
            return new String(buf, 0, pos, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }

    private String prop(String text, String key) {
        for (String line : text.split("\\r?\\n")) {
            String t = line.trim();
            if (t.startsWith(key + "=")) {
                return t.substring(key.length() + 1).trim();
            }
        }
        return null;
    }

    private String[] detectFromLog(String text) {
        String core = null;
        String version = null;
        Matcher mp = PURPUR.matcher(text);
        if (mp.find()) {
            core = "PURPUR";
            version = mp.group(1);
        }
        if (core == null) {
            mp = PAPER.matcher(text);
            if (mp.find()) {
                core = "PAPER";
                version = mp.group(1);
            }
        }
        if (core == null) {
            mp = FABRIC.matcher(text);
            if (mp.find()) {
                core = "FABRIC";
                version = mp.group(1);
            }
        }
        if (core == null) {
            mp = FORGE.matcher(text);
            if (mp.find()) {
                core = "FORGE";
                version = mp.group(1);
            }
        }
        if (core == null) {
            mp = VANILLA.matcher(text);
            if (mp.find()) {
                core = "VANILLA";
                version = mp.group(1);
            }
        }
        return new String[]{core, version};
    }

    /**
     * 优先用 readDir 已拿到的文件名判断，只有深层路径才额外 stat。
     */
    private String[] detectByNames(SftpClient sftp, Server s, List<String> names, Set<String> dirs, String jarName) {
        String sep = isWindows(s) ? "\\" : "/";
        if (dirs.contains(".fabric")) {
            return new String[]{"FABRIC", null};
        }
        if (dirs.contains("mods") && !names.contains("bukkit.yml") && !names.contains("spigot.yml")) {
            return new String[]{"FABRIC", null};
        }
        if (names.contains("paper-global.yml")) {
            return new String[]{"PAPER", null};
        }
        if (dirs.contains("config")
                && exists(sftp, sftpPath(s, s.getInstanceDir() + sep + "config" + sep + "paper-global.yml"))) {
            return new String[]{"PAPER", null};
        }
        if (names.contains("fabric-server-launcher.properties")) {
            return new String[]{"FABRIC", null};
        }
        if (dirs.contains("libraries")
                && exists(sftp, sftpPath(s, s.getInstanceDir() + sep + "libraries" + sep + "net" + sep + "minecraftforge"))) {
            return new String[]{"FORGE", null};
        }
        if (names.contains("bukkit.yml") || names.contains("spigot.yml")) {
            return new String[]{"SPIGOT", null};
        }
        if (jarName != null) {
            String low = jarName.toLowerCase();
            if (low.contains("paper")) {
                return new String[]{"PAPER", null};
            }
            if (low.contains("purpur")) {
                return new String[]{"PURPUR", null};
            }
            if (low.contains("fabric")) {
                return new String[]{"FABRIC", null};
            }
            if (low.contains("forge")) {
                return new String[]{"FORGE", null};
            }
            if (low.contains("spigot")) {
                return new String[]{"SPIGOT", null};
            }
        }
        return new String[]{null, null};
    }

    private boolean exists(SftpClient sftp, String path) {
        try {
            sftp.stat(path);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private String coreLabel(String core) {
        if (core == null) {
            return null;
        }
        switch (core) {
            case "PAPER":
                return "Paper";
            case "PURPUR":
                return "Purpur";
            case "SPIGOT":
                return "Spigot";
            case "FABRIC":
                return "Fabric";
            case "FORGE":
                return "Forge";
            case "NEOFORGE":
                return "NeoForge";
            case "VANILLA":
                return "Vanilla 原版";
            default:
                return core;
        }
    }
}
