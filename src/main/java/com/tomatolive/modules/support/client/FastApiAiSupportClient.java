package com.tomatolive.modules.support.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.modules.support.config.SupportProperties;
import com.tomatolive.modules.support.model.SupportIntent;
import com.tomatolive.modules.support.model.SupportToolSnapshot;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;

@Component
public class FastApiAiSupportClient implements AiSupportClient {

    private static final Logger log = LoggerFactory.getLogger(FastApiAiSupportClient.class);

    private final String baseUrl;
    private final String internalToken;
    private final Duration timeout;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public FastApiAiSupportClient(SupportProperties properties, ObjectMapper objectMapper) {
        String configured = properties.aiServiceBaseUrl();
        this.baseUrl = configured != null ? configured.trim().replaceAll("/+$", "") : "";
        String token = System.getenv("AI_SUPPORT_INTERNAL_TOKEN");
        this.internalToken = token != null ? token.trim() : "";
        this.timeout = Duration.ofMillis(properties.aiServiceTimeoutMs());
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder().connectTimeout(this.timeout).build();
    }

    @Override
    public Optional<AiCompositionResult> composeAnswer(
            String question,
            SupportIntent intent,
            SupportToolSnapshot evidenceSnapshot,
            String traceId) {
        if (baseUrl.isEmpty()) {
            return Optional.empty();
        }

        try {
            String body = objectMapper.writeValueAsString(Map.of(
                    "question", question,
                    "intent", intent.name(),
                    "evidence", evidenceSnapshot,
                    "traceId", traceId != null ? traceId : ""));

            HttpRequest.Builder reqBuilder = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + "/v1/support/compose"))
                    .timeout(timeout)
                    .header("Content-Type", "application/json")
                    .header("X-Trace-Id", traceId != null ? traceId : "");
            if (!internalToken.isEmpty()) {
                reqBuilder.header("X-Internal-Token", internalToken);
            }
            HttpRequest request = reqBuilder
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                log.warn("AI support service returned HTTP {} traceId={}", response.statusCode(), traceId);
                return Optional.empty();
            }

            JsonNode root = objectMapper.readTree(response.body());
            boolean available = root.path("available").asBoolean(false);
            String answer = root.path("answer").asText("");
            String provider = root.path("provider").asText("fastapi-ai");
            if (!available || answer.isBlank()) {
                return Optional.empty();
            }
            return Optional.of(new AiCompositionResult(answer.trim(), provider));
        } catch (Exception ex) {
            if (ex instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            log.warn("AI support service unavailable traceId={}: {}", traceId, ex.getMessage());
            return Optional.empty();
        }
    }
}
