package com.tomatolive.modules.support.api.dto;

import com.tomatolive.modules.support.model.DelayClassificationResult;
import com.tomatolive.modules.support.model.SupportIntent;
import com.tomatolive.modules.support.model.ToolExecutionRecord;

import java.util.List;
import java.util.UUID;

public record SupportAskResponse(
        UUID interactionId,
        UUID orderId,
        String question,
        SupportIntent intent,
        String answer,
        DelayClassificationResult delayClassification,
        List<ToolExecutionRecord> toolExecutions,
        boolean grounded,
        boolean aiProviderAvailable,
        String provider
) {
}
