package com.mcpanel.service;

import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 异步任务注册表：供各服务登记任务，统一进度查询。
 */
@Component
public class TaskRegistry {

    private final Map<String, RemoteTask> tasks = new ConcurrentHashMap<>();

    public void put(RemoteTask task) {
        tasks.put(task.id, task);
        if (tasks.size() > 200) {
            tasks.entrySet().removeIf(e -> "DONE".equals(e.getValue().phase) || "FAILED".equals(e.getValue().phase));
        }
    }

    public RemoteTask get(String taskId) {
        return tasks.get(taskId);
    }
}
