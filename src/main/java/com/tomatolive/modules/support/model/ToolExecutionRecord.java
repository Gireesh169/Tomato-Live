package com.tomatolive.modules.support.model;

import java.time.Instant;

public record ToolExecutionRecord(
        String toolName,
        String status,
        Instant executedAt,
        String summary
) {
}
