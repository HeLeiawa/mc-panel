package com.mcpanel.repository;

import com.mcpanel.entity.Backup;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface BackupRepository extends JpaRepository<Backup, Long> {
    List<Backup> findByServerIdOrderByCreatedAtDesc(Long serverId);
}
