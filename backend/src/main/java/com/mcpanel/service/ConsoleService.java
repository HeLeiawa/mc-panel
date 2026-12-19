package com.mcpanel.service;

import com.mcpanel.entity.Server;
import com.mcpanel.ssh.RconClient;
import com.mcpanel.ssh.SshConnectionManager;
import com.mcpanel.ssh.SshUtils;
import org.apache.sshd.client.session.ClientSession;
import org.apache.sshd.sftp.client.SftpClient;
import org.apache.sshd.sftp.client.SftpClientFactory;
import org.springframework.stereotype.Service;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * 控制台服务：命令发送 + 日志流推送。
 * 日志跟随使用长连 SFTP（单线程专用），无订阅者时线程自动退出，避免连接泄漏。
 */
@Service
public class ConsoleService {

    private final SshConnectionManager ssh;
    private final Map<Long, Set<Consumer<String>>> subscribers = new ConcurrentHashMap<>();
    private final Map<Long, Thread> tailThreads = new ConcurrentHashMap<>();

    public ConsoleService(SshConnectionManager ssh) {
        this.ssh = ssh;
    }

    public String sendCommand(Server server, String cmd) {
        if ("WINDOWS".equals(server.getOsType())) {
            return sendCommandWindows(server, cmd);
        }
        try (RconClient rcon = new RconClient(server.getHost(), server.getRconPort(), server.getRconPassword())) {
            return rcon.command(cmd);
        } catch (Exception e) {
            try {
                ClientSession session = ssh.getSession(server);
                SshUtils.exec(session, "screen -S mc-" + server.getId() + " -X stuff \"" + escape(cmd) + "\\n\"");
                return "";
            } catch (Exception e2) {
                throw new RuntimeException("命令执行失败: " + e2.getMessage());
            }
        }
    }

    private String sendCommandWindows(Server server, String cmd) {
        try {
            ClientSession session = ssh.getSession(server);
            String scriptPath = syncRconScript(session, server);
            // 命令写文件传递，避免中文经 cmd.exe(GBK) 解析 UTF-8 参数时乱码
            syncCommandFile(session, server, cmd);
            String command = "powershell -NoProfile -NonInteractive -ExecutionPolicy Bypass -File \"" + scriptPath + "\"";
            var r = SshUtils.exec(session, command);
            String out = r.getStdout();
            if (out.contains("RCON_ERROR:")) {
                throw new RuntimeException(out.substring(out.indexOf("RCON_ERROR:") + 11).trim());
            }
            return out.trim();
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("命令执行失败: " + e.getMessage());
        }
    }

    private void syncCommandFile(ClientSession session, Server server, String cmd) throws Exception {
        String path = "C:\\ProgramData\\mc-panel\\rcon-cmd.txt";
        try (SftpClient sftp = ssh.openSftp(server)) {
            try (OutputStream out = sftp.write(sftpPath(server, path))) {
                out.write(("\uFEFF" + cmd).getBytes(StandardCharsets.UTF_8));
            }
        }
    }

    /**
     * 脚本放英文目录 C:\ProgramData\mc-panel，避免实例目录含中文时 SSH exec 传给 cmd 后路径乱码。
     */
    private String syncRconScript(ClientSession session, Server server) throws Exception {
        String dir = "C:\\ProgramData\\mc-panel";
        String path = dir + "\\rcon-send.ps1";
        SshUtils.exec(session, "cmd /c if not exist \"" + dir + "\" mkdir \"" + dir + "\"");
        try (SftpClient sftp = ssh.openSftp(server)) {
            try (OutputStream out = sftp.write(sftpPath(server, path))) {
                // 带 UTF-8 BOM，PowerShell 才会正确按 UTF-8 读取脚本内容
                out.write(("\uFEFF" + buildRconScript(server)).getBytes(StandardCharsets.UTF_8));
            }
        }
        return path;
    }

    private String buildRconScript(Server server) {
        int port = server.getRconPort();
        String password = server.getRconPassword() == null ? "" : server.getRconPassword().replace("'", "''");
        return "[Console]::OutputEncoding = [Text.Encoding]::UTF8\r\n"
                + "$ErrorActionPreference = 'Stop'\r\n"
                + "try {\r\n"
                + "  $cmdFile = 'C:\\ProgramData\\mc-panel\\rcon-cmd.txt'\r\n"
                + "  if (-not (Test-Path $cmdFile)) { throw '命令文件不存在' }\r\n"
                + "  $cmdText = (Get-Content -Path $cmdFile -Raw -Encoding UTF8).Trim()\r\n"
                + "  if ([string]::IsNullOrEmpty($cmdText)) { throw '命令为空' }\r\n"
                + "  $client = New-Object System.Net.Sockets.TcpClient\r\n"
                + "  $client.Connect('127.0.0.1', " + port + ")\r\n"
                + "  $stream = $client.GetStream()\r\n"
                + "  $auth = [Text.Encoding]::UTF8.GetBytes('" + password + "')\r\n"
                + "  $bodyLen = 10 + $auth.Length\r\n"
                + "  $pkt = New-Object byte[] (4 + $bodyLen)\r\n"
                + "  [BitConverter]::GetBytes([int]$bodyLen).CopyTo($pkt, 0)\r\n"
                + "  [BitConverter]::GetBytes([int]1).CopyTo($pkt, 4)\r\n"
                + "  [BitConverter]::GetBytes([int]3).CopyTo($pkt, 8)\r\n"
                + "  $auth.CopyTo($pkt, 12)\r\n"
                + "  $stream.Write($pkt, 0, $pkt.Length)\r\n"
                + "  $stream.Flush()\r\n"
                + "  $buf = New-Object byte[] 65536\r\n"
                + "  $sw = [Diagnostics.Stopwatch]::StartNew()\r\n"
                + "  $authLen = 0\r\n"
                + "  while ($authLen -le 0 -and $sw.ElapsedMilliseconds -lt 3000) {\r\n"
                + "    if ($stream.DataAvailable) { $authLen = $stream.Read($buf, 0, 65536) } else { Start-Sleep -Milliseconds 50 }\r\n"
                + "  }\r\n"
                + "  if ($authLen -lt 8) { throw 'RCON 无响应，请确认服务器已开启 RCON（enable-rcon=true）并已重启' }\r\n"
                + "  $authId = [BitConverter]::ToInt32($buf, 4)\r\n"
                + "  if ($authId -eq -1) { throw 'RCON 密码错误，请在「服务器配置」中核对 rcon.password' }\r\n"
                + "  $cmdBytes = [Text.Encoding]::UTF8.GetBytes($cmdText)\r\n"
                + "  $bodyLen2 = 10 + $cmdBytes.Length\r\n"
                + "  $pkt2 = New-Object byte[] (4 + $bodyLen2)\r\n"
                + "  [BitConverter]::GetBytes([int]$bodyLen2).CopyTo($pkt2, 0)\r\n"
                + "  [BitConverter]::GetBytes([int]2).CopyTo($pkt2, 4)\r\n"
                + "  [BitConverter]::GetBytes([int]2).CopyTo($pkt2, 8)\r\n"
                + "  $cmdBytes.CopyTo($pkt2, 12)\r\n"
                + "  $stream.Write($pkt2, 0, $pkt2.Length)\r\n"
                + "  $stream.Flush()\r\n"
                + "  $n = 0\r\n"
                + "  $sw.Restart()\r\n"
                + "  while ($n -le 0 -and $sw.ElapsedMilliseconds -lt 5000) {\r\n"
                + "    if ($stream.DataAvailable) { $n = $stream.Read($buf, 0, 65536) } else { Start-Sleep -Milliseconds 50 }\r\n"
                + "  }\r\n"
                + "  if ($n -gt 0) {\r\n"
                + "    $text = [Text.Encoding]::UTF8.GetString($buf, 12, [Math]::Max(0, $n - 14))\r\n"
                + "    if ($text.Length -gt 0) { [Console]::Out.Write($text) }\r\n"
                + "  }\r\n"
                + "  $client.Close()\r\n"
                + "} catch {\r\n"
                + "  [Console]::Out.Write('RCON_ERROR:' + $_.Exception.Message)\r\n"
                + "}\r\n";
    }

    public void subscribe(Server server, Consumer<String> sink) {
        subscribers.computeIfAbsent(server.getId(), k -> ConcurrentHashMap.newKeySet()).add(sink);
        startTail(server);
        try {
            String snapshot = readTail(server, pickLogPath(server), 160 * 1024, 300);
            if (snapshot != null && !snapshot.isEmpty()) {
                sink.accept(snapshot);
            }
        } catch (Exception ignored) {
        }
    }

    /**
     * MC 原生写 logs/latest.log；我们自己部署时重定向到 logs/console.log。优先取存在的那个。
     */
    private String pickLogPath(Server server) {
        String[] files = {"latest.log", "console.log"};
        for (String f : files) {
            String p = logPath(server, f);
            try (SftpClient sftp = ssh.openSftp(server)) {
                sftp.stat(sftpPath(server, p));
                return p;
            } catch (Exception ignored) {
            }
        }
        return logPath(server, "latest.log");
    }

    public void unsubscribe(Long serverId, Consumer<String> sink) {
        Set<Consumer<String>> set = subscribers.get(serverId);
        if (set == null) {
            return;
        }
        set.remove(sink);
        if (set.isEmpty()) {
            subscribers.remove(serverId);
            Thread t = tailThreads.remove(serverId);
            if (t != null) {
                t.interrupt();
            }
            ssh.dropTailSftp(serverId);
        }
    }

    private void startTail(Server server) {
        tailThreads.computeIfAbsent(server.getId(), k -> {
            Thread t = new Thread(() -> tailLoop(server), "mc-tail-" + server.getId());
            t.setDaemon(true);
            t.start();
            return t;
        });
    }

    private void tailLoop(Server server) {
        String logPath = pickLogPath(server);
        long lastSize = -1;
        try {
            while (!Thread.currentThread().isInterrupted()) {
                Set<Consumer<String>> subs = subscribers.get(server.getId());
                if (subs == null || subs.isEmpty()) {
                    break;
                }
                try {
                    SftpClient sftp = ssh.getTailSftp(server);
                    long size = sizeOf(sftp, server, logPath);
                    if (size < 0) {
                        String next = pickLogPath(server);
                        if (!next.equals(logPath)) {
                            logPath = next;
                            lastSize = -1;
                        }
                    } else if (lastSize < 0) {
                        lastSize = size;
                    } else if (size > lastSize) {
                        String delta = readRange(sftp, server, logPath, lastSize, size);
                        lastSize = size;
                        if (delta != null && !delta.isEmpty()) {
                            for (Consumer<String> sink : subscribers.getOrDefault(server.getId(), Set.of())) {
                                sink.accept(delta);
                            }
                        }
                    } else if (size < lastSize) {
                        lastSize = size;
                        String snapshot = readRange(sftp, server, logPath, 0, size);
                        if (snapshot != null) {
                            String tail = lastLines(snapshot, 300);
                            for (Consumer<String> sink : subscribers.getOrDefault(server.getId(), Set.of())) {
                                sink.accept("\n[面板] 日志已轮转\n" + tail);
                            }
                        }
                    }
                } catch (Exception e) {
                    ssh.dropTailSftp(server.getId());
                }
                try {
                    Thread.sleep(3000);
                } catch (InterruptedException e) {
                    return;
                }
            }
        } finally {
            tailThreads.remove(server.getId());
            ssh.dropTailSftp(server.getId());
        }
    }

    private long sizeOf(SftpClient sftp, Server s, String path) {
        try {
            return sftp.stat(sftpPath(s, path)).getSize();
        } catch (Exception e) {
            return -1;
        }
    }

    private String readRange(SftpClient sftp, Server server, String path, long from, long to) throws Exception {
        String sp = sftpPath(server, path);
        long start = from;
        int len = (int) (to - from);
        if (len <= 0) {
            return "";
        }
        if (len > 512 * 1024) {
            start = to - 512 * 1024;
            len = 512 * 1024;
        }
        byte[] buf = new byte[len];
        int pos = 0;
        try (SftpClient.CloseableHandle handle = sftp.open(sp, SftpClient.OpenMode.Read)) {
            while (pos < len) {
                int n = sftp.read(handle, start + pos, buf, pos, len - pos);
                if (n <= 0) {
                    break;
                }
                pos += n;
            }
        }
        return new String(buf, 0, pos, StandardCharsets.UTF_8);
    }

    public String readTail(Server server, String path, long maxBytes, int maxLines) throws Exception {
        try (SftpClient sftp = ssh.openSftp(server)) {
            String sp = sftpPath(server, path);
            long size;
            try {
                size = sftp.stat(sp).getSize();
            } catch (Exception e) {
                return "";
            }
            if (size <= 0) {
                return "";
            }
            long offset = Math.max(0, size - maxBytes);
            int len = (int) (size - offset);
            byte[] buf = new byte[len];
            int pos = 0;
            try (SftpClient.CloseableHandle handle = sftp.open(sp, SftpClient.OpenMode.Read)) {
                while (pos < len) {
                    int n = sftp.read(handle, offset + pos, buf, pos, len - pos);
                    if (n <= 0) {
                        break;
                    }
                    pos += n;
                }
            }
            return lastLines(new String(buf, 0, pos, StandardCharsets.UTF_8), maxLines);
        }
    }

    public String logPath(Server server, String file) {
        return "WINDOWS".equals(server.getOsType())
                ? server.getInstanceDir().replace('/', '\\') + "\\logs\\" + file
                : server.getInstanceDir() + "/logs/" + file;
    }

    private String lastLines(String text, int n) {
        String[] lines = text.split("\\r?\\n");
        int start = Math.max(0, lines.length - n);
        StringBuilder sb = new StringBuilder();
        for (int i = start; i < lines.length; i++) {
            sb.append(lines[i]).append('\n');
        }
        return sb.toString();
    }

    private String sftpPath(Server s, String path) {
        String p = path.replace('\\', '/');
        if ("WINDOWS".equals(s.getOsType()) && p.matches("^[a-zA-Z]:/.*")) {
            p = "/" + p;
        }
        return p;
    }

    private String escape(String cmd) {
        return cmd.replace("\"", "\\\"").replace("$", "\\$");
    }
}
