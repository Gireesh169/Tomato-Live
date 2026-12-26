package com.tomatolive.modules.support.model;

import java.time.Instant;
import java.util.List;

public record DelayClassificationResult(
        DelayCause cause,
        double confidence,
        List<DelayEvidenceItem> evidence,
        Instant evaluatedAt
) {
}
