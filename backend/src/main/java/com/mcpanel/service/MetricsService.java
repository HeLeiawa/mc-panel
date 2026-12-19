package com.mcpanel.service;

import com.mcpanel.entity.Server;
import com.mcpanel.repository.ServerRepository;
import com.mcpanel.ssh.SshConnectionManager;
import com.mcpanel.ssh.SshUtils;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.Map;

/**
 * 服务器资源占用采集：MC 进程 CPU/内存/线程、系统内存、磁盘。
 */
@Service
public class MetricsService {

    private final ServerRepository repo;
    private final SshConnectionManager ssh;
    private final Map<Long, Map<String, Object>> cache = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<Long, Long> cacheTime = new java.util.concurrent.ConcurrentHashMap<>();

    public MetricsService(ServerRepository repo, SshConnectionManager ssh) {
        this.repo = repo;
        this.ssh = ssh;
    }

    public Map<String, Object> metrics(Long id) {
        long now = System.currentTimeMillis();
        Long t = cacheTime.get(id);
        if (t != null && now - t < 15000) {
            Map<String, Object> cached = cache.get(id);
            if (cached != null) {
                return cached;
            }
        }
        Server s = repo.findById(id).orElseThrow(() -> new RuntimeException("服务器不存在"));
        Map<String, Object> m = new HashMap<>();
        try {
            if ("WINDOWS".equals(s.getOsType())) {
                collectWindows(s, m);
            } else {
                collectLinux(s, m);
            }
        } catch (Exception e) {
            m.put("error", e.getMessage());
        }
        cache.put(id, m);
        cacheTime.put(id, now);
        return m;
    }

    private void collectWindows(Server s, Map<String, Object> m) throws Exception {
        String dir = s.getInstanceDir().replace('/', '\\');
        // 直接取盘符，避免把中文路径塞进 PowerShell 命令（编码会乱）
        String drive = dir.matches("^[a-zA-Z]:.*") ? dir.substring(0, 1) : "C";
        String cmd = "powershell -NoProfile -Command \""
                + "$ErrorActionPreference='SilentlyContinue'; "
                + "$p=Get-Process java | Sort-Object WorkingSet64 -Descending | Select-Object -First 1; "
                + "if($p){$t1=$p.TotalProcessorTime.TotalMilliseconds; Start-Sleep -Milliseconds 800; "
                + "$p2=Get-Process -Id $p.Id; $t2=$p2.TotalProcessorTime.TotalMilliseconds; "
                + "$cores=[Environment]::ProcessorCount; "
                + "$cpu=[math]::Round(($t2-$t1)/(800*$cores)*100,1); "
                + "Write-Output ('PROC_CPU='+$cpu); "
                + "Write-Output ('PROC_MEM='+[math]::Round($p.WorkingSet64/1MB,1)); "
                + "Write-Output ('PROC_THREADS='+$p.Threads.Count); "
                + "Write-Output ('PROC_UPTIME='+[math]::Round(((Get-Date)-$p.StartTime).TotalMinutes,0))} "
                + "$os=Get-CimInstance Win32_OperatingSystem; "
                + "Write-Output ('SYS_MEM_TOTAL='+[math]::Round($os.TotalVisibleMemorySize/1024,0)); "
                + "Write-Output ('SYS_MEM_FREE='+[math]::Round($os.FreePhysicalMemory/1024,0)); "
                + "$d=Get-PSDrive -Name '" + drive + "'; "
                + "Write-Output ('DISK_USED='+[math]::Round($d.Used/1GB,1)); "
                + "Write-Output ('DISK_FREE='+[math]::Round($d.Free/1GB,1))\"";
        var r = SshUtils.exec(ssh.getSession(s), cmd);
        parse(m, r.getStdout());
    }

    private void collectLinux(Server s, Map<String, Object> m) throws Exception {
        String jar = (s.getJarFile() == null || s.getJarFile().isEmpty()) ? "server.jar" : s.getJarFile();
        String cmd = "pid=$(pgrep -f \"" + jar + "\" | head -1); "
                + "if [ -n \"$pid\" ]; then "
                + "echo PROC_CPU=$(ps -p $pid -o %cpu= | tr -d ' '); "
                + "echo PROC_MEM=$(ps -p $pid -o rss= | awk '{printf \"%.1f\", $1/1024}'); "
                + "echo PROC_THREADS=$(ps -p $pid -o nlwp= | tr -d ' '); "
                + "echo PROC_UPTIME=$(ps -p $pid -o etimes= | awk '{printf \"%d\", $1/60}'); "
                + "fi; "
                + "echo SYS_MEM_TOTAL=$(free -m | awk '/Mem:/{print $2}'); "
                + "echo SYS_MEM_FREE=$(free -m | awk '/Mem:/{print $7}'); "
                + "echo DISK_USED=$(df -m '" + s.getInstanceDir() + "' | awk 'NR==2{printf \"%.1f\", $3/1024}'); "
                + "echo DISK_FREE=$(df -m '" + s.getInstanceDir() + "' | awk 'NR==2{printf \"%.1f\", $4/1024}')";
        var r = SshUtils.exec(ssh.getSession(s), cmd);
        parse(m, r.getStdout());
    }

    private void parse(Map<String, Object> m, String out) {
        for (String line : out.split("\\r?\\n")) {
            line = line.trim();
            int i = line.indexOf('=');
            if (i <= 0) {
                continue;
            }
            String key = line.substring(0, i).trim();
            String val = line.substring(i + 1).trim();
            if (val.isEmpty()) {
                continue;
            }
            switch (key) {
                case "PROC_CPU" -> m.put("procCpu", toDouble(val));
                case "PROC_MEM" -> m.put("procMemMb", toDouble(val));
                case "PROC_THREADS" -> m.put("procThreads", toInt(val));
                case "PROC_UPTIME" -> m.put("procUptimeMin", toInt(val));
                case "SYS_MEM_TOTAL" -> m.put("sysMemTotalMb", toInt(val));
                case "SYS_MEM_FREE" -> m.put("sysMemFreeMb", toInt(val));
                case "DISK_USED" -> m.put("diskUsedGb", toDouble(val));
                case "DISK_FREE" -> m.put("diskFreeGb", toDouble(val));
                default -> {
                }
            }
        }
    }

    private double toDouble(String v) {
        try {
            return Double.parseDouble(v.replace(",", ".").replace("%", ""));
        } catch (Exception e) {
            return 0;
        }
    }

    private int toInt(String v) {
        try {
            return (int) Double.parseDouble(v.replace(",", "."));
        } catch (Exception e) {
            return 0;
        }
    }
}
