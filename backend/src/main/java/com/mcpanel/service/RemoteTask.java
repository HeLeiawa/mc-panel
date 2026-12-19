package com.mcpanel.service;

/**
 * 异步远程任务（下载/上传/安装）的进度模型。
 */
public class RemoteTask {

    public final String id;

    public volatile String phase = "PREPARE";
    public volatile String message = "";
    public volatile int percent = 0;
    public volatile long downloaded = 0;
    public volatile long total = 0;
    public volatile String error;

    public RemoteTask(String id) {
        this.id = id;
    }
}
