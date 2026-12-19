package com.mcpanel.ssh;

import com.mcpanel.entity.Server;
import com.mcpanel.security.CryptoUtil;
import org.apache.sshd.client.SshClient;
import org.apache.sshd.client.session.ClientSession;
import org.apache.sshd.common.keyprovider.FileKeyPairProvider;
import org.apache.sshd.common.util.net.SshdSocketAddress;
import org.apache.sshd.sftp.client.SftpClient;
import org.apache.sshd.sftp.client.SftpClientFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * SSH 连接池：按服务器缓存 ClientSession，失效自动重连。
 */
@Component
public class SshConnectionManager {

    private static final Logger log = LoggerFactory.getLogger(SshConnectionManager.class);

    private final Map<Long, ClientSession> sessions = new ConcurrentHashMap<>();
    private final Map<Long, Integer> tunnelPorts = new ConcurrentHashMap<>();
    private final Map<Long, org.apache.sshd.sftp.client.SftpClient> tailSftp = new ConcurrentHashMap<>();
    private final CryptoUtil cryptoUtil;
    private SshClient client;

    public SshConnectionManager(CryptoUtil cryptoUtil) {
        this.cryptoUtil = cryptoUtil;
    }

    @PostConstruct
    public void init() {
        client = SshClient.setUpDefaultClient();
        client.start();
    }

    @PreDestroy
    public void destroy() {
        closeAll();
        if (client != null) {
            try {
                client.stop();
            } catch (Exception ignored) {
            }
        }
    }

    public ClientSession getSession(Server server) throws Exception {
        ClientSession session = sessions.get(server.getId());
        if (session != null && session.isOpen() && session.isAuthenticated()) {
            return session;
        }
        if (session != null) {
            closeQuietly(session);
        }
        session = connect(server);
        sessions.put(server.getId(), session);
        return session;
    }

    private ClientSession connect(Server server) throws Exception {
        Exception last = null;
        for (int attempt = 1; attempt <= 3; attempt++) {
            try {
                return doConnect(server);
            } catch (Exception e) {
                last = e;
                if (attempt < 3) {
                    try {
                        // 递增退避，避免快速重试把目标 sshd 打到限流
                        Thread.sleep(attempt == 1 ? 400 : 1200);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
        }
        throw last;
    }

    private ClientSession doConnect(Server server) throws Exception {
        ClientSession session = client
                .connect(server.getSshUsername(), server.getHost(), server.getSshPort())
                .verify(10, TimeUnit.SECONDS)
                .getSession();
        Path tmpKey = null;
        try {
            if ("KEY".equalsIgnoreCase(server.getAuthType())) {
                String privateKey = cryptoUtil.decrypt(server.getSecretEnc());
                tmpKey = Files.createTempFile("mc-panel-key-", ".pem");
                Files.write(tmpKey, privateKey.getBytes(StandardCharsets.UTF_8));
                session.setKeyIdentityProvider(new FileKeyPairProvider(tmpKey));
            } else {
                session.addPasswordIdentity(cryptoUtil.decrypt(server.getSecretEnc()));
            }
            session.auth().verify(15, TimeUnit.SECONDS);
            return session;
        } catch (Exception e) {
            closeQuietly(session);
            throw e;
        } finally {
            if (tmpKey != null) {
                try {
                    Files.deleteIfExists(tmpKey);
                } catch (Exception ignored) {
                }
            }
        }
    }

    public void close(Long serverId) {
        ClientSession session = sessions.remove(serverId);
        tunnelPorts.remove(serverId);
        closeSftp(tailSftp.remove(serverId));
        closeQuietly(session);
    }

    /**
     * 日志跟随专用的长连 SFTP 客户端（只由 tail 单线程使用），避免每次轮询都新建 channel。
     */
    public org.apache.sshd.sftp.client.SftpClient getTailSftp(Server server) throws Exception {
        org.apache.sshd.sftp.client.SftpClient cached = tailSftp.get(server.getId());
        if (cached != null && cached.isOpen()) {
            return cached;
        }
        synchronized (this) {
            cached = tailSftp.get(server.getId());
            if (cached != null && cached.isOpen()) {
                return cached;
            }
            closeSftp(cached);
            org.apache.sshd.sftp.client.SftpClient client =
                    org.apache.sshd.sftp.client.SftpClientFactory.instance().createSftpClient(getSession(server));
            tailSftp.put(server.getId(), client);
            return client;
        }
    }

    /**
     * 打开 SFTP 通道。失败时重建会话重试一次，解决"会话看似可用但 SFTP 子系统无响应"的偶发超时。
     */
    public SftpClient openSftp(Server server) throws Exception {
        try {
            return SftpClientFactory.instance().createSftpClient(getSession(server));
        } catch (Exception first) {
            close(server.getId());
            try {
                Thread.sleep(400);
            } catch (InterruptedException ignored) {
            }
            return SftpClientFactory.instance().createSftpClient(getSession(server));
        }
    }

    public void dropTailSftp(Long serverId) {
        closeSftp(tailSftp.remove(serverId));
    }

    private void closeSftp(org.apache.sshd.sftp.client.SftpClient client) {
        if (client != null) {
            try {
                client.close();
            } catch (Exception ignored) {
            }
        }
    }

    /**
     * 为服务器的 RCON 端口建立 SSH 本地转发，返回本地端口。
     * RCON 通常只监听服务器内网，面板无法直连，必须走 SSH 隧道。
     */
    public int ensureRconTunnel(Server server) throws Exception {
        Integer cached = tunnelPorts.get(server.getId());
        if (cached != null) {
            return cached;
        }
        synchronized (this) {
            cached = tunnelPorts.get(server.getId());
            if (cached != null) {
                return cached;
            }
            ClientSession session = getSession(server);
            int localPort;
            try (java.net.ServerSocket ss = new java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))) {
                localPort = ss.getLocalPort();
            }
            session.startLocalPortForwarding(
                    new SshdSocketAddress("127.0.0.1", localPort),
                    new SshdSocketAddress("127.0.0.1", server.getRconPort()));
            tunnelPorts.put(server.getId(), localPort);
            return localPort;
        }
    }

    public void closeAll() {
        sessions.values().forEach(this::closeQuietly);
        sessions.clear();
        tunnelPorts.clear();
        tailSftp.values().forEach(this::closeSftp);
        tailSftp.clear();
    }

    private void closeQuietly(ClientSession session) {
        if (session != null) {
            try {
                session.close();
            } catch (Exception ignored) {
            }
        }
    }
}
