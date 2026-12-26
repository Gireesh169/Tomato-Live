package com.tomatolive.modules.support.client;

import com.tomatolive.modules.support.model.SupportIntent;
import com.tomatolive.modules.support.model.SupportToolSnapshot;

import java.util.Optional;

/**
 * Abstraction over the external AI composition service (FastAPI / LLM provider).
 * Receives only pre-authorized tool evidence — never database credentials or raw DB access.
 */
public interface AiSupportClient {

    record AiCompositionResult(String answer, String provider) {
    }

    Optional<AiCompositionResult> composeAnswer(
            String question,
            SupportIntent intent,
            SupportToolSnapshot evidenceSnapshot,
            String traceId);
}
