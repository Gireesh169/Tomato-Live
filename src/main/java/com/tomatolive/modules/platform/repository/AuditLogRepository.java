package com.tomatolive.modules.platform.repository;

import com.tomatolive.modules.platform.domain.AuditLog;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface AuditLogRepository extends JpaRepository<AuditLog, UUID> {

    List<AuditLog> findByActorUserIdOrderByCreatedAtDesc(UUID actorUserId);

    List<AuditLog> findByActionOrderByCreatedAtDesc(String action);
}
