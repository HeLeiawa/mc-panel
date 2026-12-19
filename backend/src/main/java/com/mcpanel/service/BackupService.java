package com.mcpanel.service;

import com.mcpanel.entity.Backup;
import com.mcpanel.entity.Server;
import com.mcpanel.repository.BackupRepository;
import com.mcpanel.repository.ServerRepository;
import com.mcpanel.ssh.ExecResult;
import com.mcpanel.ssh.SshConnectionManager;
import com.mcpanel.ssh.SshUtils;
import org.apache.sshd.client.session.ClientSession;
import org.apache.sshd.sftp.client.SftpClient;
import org.apache.sshd.sftp.client.SftpClientFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class BackupService {

    private final ServerRepository repo;
    private final BackupRepository backupRepo;
    private final SshConnectionManager ssh;
    private final ConsoleService consoleService;
    private final ServerService serverService;
    private final String storageRoot;

    public BackupService(ServerRepository repo, BackupRepository backupRepo, SshConnectionManager ssh,
                         ConsoleService consoleService, ServerService serverService,
                         @Value("${mcpanel.backup-dir:./data/backups}") String storageRoot) {
        this.repo = repo;
        this.backupRepo = backupRepo;
        this.ssh = ssh;
        this.consoleService = consoleService;
        this.serverService = serverService;
        this.storageRoot = storageRoot;
    }

    public Map<String, Object> create(Long serverId, String scope, String name) {
        Server s = repo.findById(serverId).orElseThrow(() -> new RuntimeException("服务器不存在"));
        if ("WINDOWS".equals(s.getOsType())) {
            throw new RuntimeException("Windows 备份暂未支持，请使用 Linux 服务器");
        }
        try {
            consoleService.sendCommand(s, "save-all");
        } catch (Exception ignored) {
        }
        String ts = String.valueOf(System.currentTimeMillis());
        String remoteTmp = "/tmp/mc-backup-" + serverId + "-" + ts + ".tar.gz";
        String target = "WORLD".equalsIgnoreCase(scope) ? "world" : ".";
        String cmd = "cd '" + s.getInstanceDir() + "' && tar czf '" + remoteTmp + "' " + target;
        try {
            ClientSession session = ssh.getSession(s);
            ExecResult r = SshUtils.exec(session, cmd);
            if (!r.isSuccess() && !r.getStderr().isEmpty()) {
                throw new RuntimeException("远程打包失败: " + r.getStderr().trim());
            }
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("远程打包失败: " + e.getMessage());
        }

        File localDir = new File(storageRoot, String.valueOf(serverId));
        localDir.mkdirs();
        String safeName = (name == null || name.isEmpty()) ? "backup-" + ts : name.replaceAll("[^a-zA-Z0-9\\-_\\u4e00-\\u9fa5]", "_");
        File localFile = new File(localDir, safeName + ".tar.gz");
        try (SftpClient sftp = SftpClientFactory.instance().createSftpClient(ssh.getSession(s))) {
            try (InputStream in = sftp.read(remoteTmp); OutputStream out = new FileOutputStream(localFile)) {
                in.transferTo(out);
            }
            sftp.remove(remoteTmp);
        } catch (Exception e) {
            throw new RuntimeException("下载备份失败: " + e.getMessage());
        }

        Backup b = new Backup();
        b.setServerId(serverId);
        b.setName(safeName);
        b.setScope(scope);
        b.setSize(localFile.length());
        b.setStoragePath(localFile.getAbsolutePath());
        b.setCreatedAt(LocalDateTime.now());
        backupRepo.save(b);

        Map<String, Object> m = new HashMap<>();
        m.put("id", b.getId());
        m.put("name", b.getName());
        m.put("size", b.getSize());
        return m;
    }

    public List<Backup> list(Long serverId) {
        return backupRepo.findByServerIdOrderByCreatedAtDesc(serverId);
    }

    public void restore(Long serverId, Long backupId) {
        Server s = repo.findById(serverId).orElseThrow(() -> new RuntimeException("服务器不存在"));
        Backup b = backupRepo.findById(backupId).orElseThrow(() -> new RuntimeException("备份不存在"));
        if ("WINDOWS".equals(s.getOsType())) {
            throw new RuntimeException("Windows 恢复暂未支持");
        }
        String remoteTmp = "/tmp/mc-restore-" + serverId + "-" + System.currentTimeMillis() + ".tar.gz";
        try (SftpClient sftp = SftpClientFactory.instance().createSftpClient(ssh.getSession(s))) {
            try (InputStream in = new java.io.FileInputStream(b.getStoragePath());
                 OutputStream out = sftp.write(remoteTmp)) {
                in.transferTo(out);
            }
        } catch (Exception e) {
            throw new RuntimeException("上传备份失败: " + e.getMessage());
        }

        try {
            ClientSession session = ssh.getSession(s);
            if (serverService.isRunning(s)) {
                try {
                    consoleService.sendCommand(s, "stop");
                } catch (Exception ignored) {
                }
                try {
                    Thread.sleep(3000);
                } catch (InterruptedException ignored) {
                }
            }
            String cmd = "cd '" + s.getInstanceDir() + "' && tar xzf '" + remoteTmp + "' && rm -f '" + remoteTmp + "'";
            ExecResult r = SshUtils.exec(session, cmd);
            if (!r.isSuccess() && !r.getStderr().isEmpty()) {
                throw new RuntimeException("恢复失败: " + r.getStderr().trim());
            }
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("恢复失败: " + e.getMessage());
        }
    }

    public void delete(Long backupId) {
        Backup b = backupRepo.findById(backupId).orElseThrow(() -> new RuntimeException("备份不存在"));
        File f = new File(b.getStoragePath());
        if (f.exists()) {
            f.delete();
        }
        backupRepo.deleteById(backupId);
    }
}
