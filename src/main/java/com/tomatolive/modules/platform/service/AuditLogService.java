package com.tomatolive.modules.platform.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.common.api.TraceIdFilter;
import com.tomatolive.modules.auth.domain.User;
import com.tomatolive.modules.platform.domain.AuditLog;
import com.tomatolive.modules.platform.repository.AuditLogRepository;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.Map;
import java.util.UUID;

/**
 * Persists structured append-only security/domain audit logs without storing sensitive credentials.
 */
@Service
public class AuditLogService {

    private final AuditLogRepository auditLogRepository;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public AuditLogService(AuditLogRepository auditLogRepository, ObjectMapper objectMapper, Clock clock) {
        this.auditLogRepository = auditLogRepository;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    public AuditLog record(
            User actor,
            String actorRole,
            String action,
            String resourceType,
            UUID resourceId,
            String outcome,
            Map<String, Object> metadata) {
        String traceId = MDC.get(TraceIdFilter.TRACE_ID_MDC_KEY);
        String metadataJson = toJson(metadata);
        return auditLogRepository.save(new AuditLog(
                actor,
                actorRole,
                action,
                resourceType,
                resourceId,
                outcome,
                traceId,
                metadataJson,
                clock.instant()));
    }

    private String toJson(Map<String, Object> metadata) {
        if (metadata == null || metadata.isEmpty()) {
            return "{}";
        }
        try {
            return objectMapper.writeValueAsString(metadata);
        } catch (JsonProcessingException ex) {
            return "{}";
        }
    }
}
