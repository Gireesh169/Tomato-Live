package com.tomatolive.modules.support.model;

import java.time.Instant;

public record DelayEvidenceItem(
        String source,
        String observation,
        Instant timestamp
) {
}
