package com.mcpanel.ssh;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/**
 * Minecraft RCON 协议客户端（Source RCON），跨平台执行服务端命令。
 */
public class RconClient implements AutoCloseable {

    private static final int TYPE_RESPONSE = 0;
    private static final int TYPE_COMMAND = 2;
    private static final int TYPE_AUTH = 3;

    private final Socket socket;
    private final DataInputStream in;
    private final DataOutputStream out;
    private int requestId = 0;

    public RconClient(String host, int port, String password) throws IOException {
        socket = new Socket();
        socket.connect(new InetSocketAddress(host, port), 1500);
        socket.setSoTimeout(3000);
        in = new DataInputStream(socket.getInputStream());
        out = new DataOutputStream(socket.getOutputStream());
        authenticate(password);
    }

    private void authenticate(String password) throws IOException {
        int id = ++requestId;
        writePacket(id, TYPE_AUTH, password.getBytes(StandardCharsets.UTF_8));
        int rid = readPacket();
        if (rid == -1) {
            throw new IOException("RCON 认证失败");
        }
    }

    public synchronized String command(String cmd) throws IOException {
        int id = ++requestId;
        writePacket(id, TYPE_COMMAND, cmd.getBytes(StandardCharsets.UTF_8));
        String response = readResponseBody(id);
        return response == null ? "" : response;
    }

    private void writePacket(int id, int type, byte[] body) throws IOException {
        int length = 10 + body.length;
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        DataOutputStream d = new DataOutputStream(buf);
        d.writeInt(length);
        d.writeInt(id);
        d.writeInt(type);
        d.write(body);
        d.writeByte(0);
        d.writeByte(0);
        out.write(buf.toByteArray());
        out.flush();
    }

    private int readPacket() throws IOException {
        int length = in.readInt();
        int id = in.readInt();
        int type = in.readInt();
        int bodyLen = length - 10;
        if (bodyLen > 0) {
            byte[] body = new byte[bodyLen];
            in.readFully(body);
        }
        in.readFully(new byte[2]);
        return id;
    }

    private String readResponseBody(int expectedId) throws IOException {
        while (true) {
            int length = in.readInt();
            int id = in.readInt();
            int type = in.readInt();
            int bodyLen = length - 10;
            byte[] body = new byte[Math.max(bodyLen, 0)];
            if (bodyLen > 0) {
                in.readFully(body);
            }
            in.readFully(new byte[2]);
            if (type == TYPE_RESPONSE && id == expectedId) {
                return new String(body, StandardCharsets.UTF_8);
            }
        }
    }

    @Override
    public void close() {
        try {
            socket.close();
        } catch (Exception ignored) {
        }
    }
}
