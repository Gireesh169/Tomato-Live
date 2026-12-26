package com.tomatolive.modules.support.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.modules.auth.repository.UserRepository;
import com.tomatolive.modules.auth.security.AuthenticatedUser;
import com.tomatolive.modules.order.domain.Order;
import com.tomatolive.modules.support.api.dto.SupportAskRequest;
import com.tomatolive.modules.support.api.dto.SupportAskResponse;
import com.tomatolive.modules.support.client.AiSupportClient;
import com.tomatolive.modules.support.domain.SupportInteraction;
import com.tomatolive.modules.support.model.DelayClassificationResult;
import com.tomatolive.modules.support.model.SupportIntent;
import com.tomatolive.modules.support.model.SupportToolSnapshot;
import com.tomatolive.modules.support.model.ToolExecutionRecord;
import com.tomatolive.modules.support.repository.SupportInteractionRepository;
import com.tomatolive.modules.tracking.model.EtaEstimate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
public class SupportOrchestratorService {

    private static final Logger log = LoggerFactory.getLogger(SupportOrchestratorService.class);

    private final AuthorizedSupportTools tools;
    private final AiSupportClient aiClient;
    private final ResponseGroundingValidator groundingValidator;
    private final SupportInteractionRepository interactionRepository;
    private final UserRepository userRepository;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public SupportOrchestratorService(
            AuthorizedSupportTools tools,
            AiSupportClient aiClient,
            ResponseGroundingValidator groundingValidator,
            SupportInteractionRepository interactionRepository,
            UserRepository userRepository,
            ObjectMapper objectMapper,
            Clock clock) {
        this.tools = tools;
        this.aiClient = aiClient;
        this.groundingValidator = groundingValidator;
        this.interactionRepository = interactionRepository;
        this.userRepository = userRepository;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    @Transactional
    public SupportAskResponse ask(SupportAskRequest request, AuthenticatedUser principal, String traceId) {
        Instant now = clock.instant();
        // Always authorize caller ownership of orderId before executing tools or invoking AI.
        Order order = tools.loadAuthorizedOrder(request.orderId(), principal);
        SupportIntent intent = classifyIntent(request.question());

        List<ToolExecutionRecord> executions = new ArrayList<>();
        if (intent == SupportIntent.UNSUPPORTED) {
            String refusal = "I can only help with two questions right now: 'Where is my order?' and 'Why is my order late?'.";
            SupportInteraction saved = interactionRepository.save(SupportInteraction.aiSupport(
                    order, order.getCustomer(), userRepository.getReferenceById(principal.id()),
                    "AI_SUPPORT_UNSUPPORTED", request.question(),
                    toJson(Map.of("intent", intent.name(), "traceId", traceId)), now));
            return new SupportAskResponse(
                    saved.getId(), order.getId(), request.question(), intent, refusal,
                    null, executions, true, false, "deterministic-policy");
        }

        // Gather authorized evidence through backend tools (never give AI direct DB access).
        SupportToolSnapshot.OrderStatusData status = tools.getOrderStatus(order.getId(), principal);
        executions.add(new ToolExecutionRecord("getOrderStatus", "OK", now, "status=" + status.status()));

        SupportToolSnapshot.RiderLocationData location = tools.getLatestRiderLocation(order.getId(), principal);
        executions.add(new ToolExecutionRecord("getLatestRiderLocation",
                location.available() ? "OK" : "UNAVAILABLE", now,
                location.available() ? "ageSeconds=" + location.ageSeconds() : location.reason()));

        EtaEstimate eta = tools.getCurrentETA(order.getId(), principal);
        executions.add(new ToolExecutionRecord("getCurrentETA",
                "AVAILABLE".equals(eta.status()) ? "OK" : "UNAVAILABLE", now,
                "AVAILABLE".equals(eta.status()) ? "durationSeconds=" + eta.durationSeconds() : eta.reason()));

        List<SupportToolSnapshot.TimelineEntry> timeline = tools.getOrderTimeline(order.getId(), principal);
        executions.add(new ToolExecutionRecord("getOrderTimeline", "OK", now, "events=" + timeline.size()));

        SupportToolSnapshot.RestaurantPrepData prep = tools.getRestaurantPreparationStatus(order.getId(), principal);
        executions.add(new ToolExecutionRecord("getRestaurantPreparationStatus", "OK", now,
                "prepExceeded=" + prep.prepExceeded()));

        DelayClassificationResult delayEvidence = tools.getDelayEvidence(order.getId(), principal);
        executions.add(new ToolExecutionRecord("getDelayEvidence", "OK", now,
                "cause=" + delayEvidence.cause() + ",confidence=" + delayEvidence.confidence()));

        SupportToolSnapshot snapshot = new SupportToolSnapshot(status, location, eta, timeline, prep, delayEvidence);

        Optional<AiSupportClient.AiCompositionResult> aiResult =
                aiClient.composeAnswer(request.question(), intent, snapshot, traceId);

        String finalAnswer;
        boolean aiAvailable = aiResult.isPresent();
        String provider;
        if (aiResult.isPresent() && groundingValidator.isGrounded(aiResult.get().answer(), snapshot)) {
            finalAnswer = aiResult.get().answer();
            provider = aiResult.get().provider();
        } else {
            if (aiResult.isPresent()) {
                log.warn("Rejected ungrounded AI response for orderId={} traceId={}; using verified evidence summary",
                        order.getId(), traceId);
                provider = "evidence-fallback-guard";
            } else {
                provider = "evidence-fallback-ai-unavailable";
            }
            finalAnswer = buildEvidenceGroundedFallback(intent, snapshot, now);
        }

        SupportInteraction saved = interactionRepository.save(SupportInteraction.aiSupport(
                order,
                order.getCustomer(),
                userRepository.getReferenceById(principal.id()),
                "AI_SUPPORT_" + intent.name(),
                request.question(),
                toJson(Map.of(
                        "intent", intent.name(),
                        "delayCause", delayEvidence.cause().name(),
                        "confidence", delayEvidence.confidence(),
                        "toolExecutions", executions,
                        "provider", provider,
                        "aiProviderAvailable", aiAvailable,
                        "traceId", traceId)),
                now));

        log.info("support_event=ASK_COMPLETED interactionId={} orderId={} intent={} cause={} provider={} traceId={}",
                saved.getId(), order.getId(), intent, delayEvidence.cause(), provider, traceId);

        return new SupportAskResponse(
                saved.getId(),
                order.getId(),
                request.question(),
                intent,
                finalAnswer,
                delayEvidence,
                executions,
                true,
                aiAvailable,
                provider);
    }

    static SupportIntent classifyIntent(String question) {
        if (question == null) {
            return SupportIntent.UNSUPPORTED;
        }
        String q = question.toLowerCase(Locale.ROOT);
        if (q.contains("late") || q.contains("delay") || q.contains("taking so long") || q.contains("slow") || q.contains("why")) {
            if (q.contains("order") || q.contains("delivery") || q.contains("food") || q.contains("late") || q.contains("delay")) {
                return SupportIntent.WHY_IS_MY_ORDER_LATE;
            }
        }
        if (q.contains("where")
                || q.contains("status")
                || q.contains("track")
                || q.contains("eta")
                || q.contains("arrive")
                || q.contains("accepted")
                || q.contains("ready")
                || q.contains("picked up")
                || q.contains("estimated")
                || q.contains("delivery time")) {
            if (q.contains("order")
                    || q.contains("delivery")
                    || q.contains("food")
                    || q.contains("rider")
                    || q.contains("restaurant")
                    || q.contains("eta")) {
                return SupportIntent.WHERE_IS_MY_ORDER;
            }
        }
        return SupportIntent.UNSUPPORTED;
    }

    private String buildEvidenceGroundedFallback(SupportIntent intent, SupportToolSnapshot s, Instant now) {
        StringBuilder sb = new StringBuilder();
        sb.append("Order ").append(s.orderStatus().orderNumber() != null ? s.orderStatus().orderNumber() : s.orderStatus().orderId())
                .append(" is currently ").append(s.orderStatus().status()).append(". ");

        if (intent == SupportIntent.WHERE_IS_MY_ORDER) {
            if (s.riderLocation().available()) {
                sb.append("Latest rider location recorded ").append(s.riderLocation().ageSeconds()).append("s ago");
                if (s.riderLocation().signalLost()) {
                    sb.append(" (location signal is currently stale)");
                }
                sb.append(". ");
            } else {
                sb.append("Live rider location is unavailable (").append(s.riderLocation().reason()).append("). ");
            }

            if (s.eta() != null && "AVAILABLE".equals(s.eta().status()) && s.eta().durationSeconds() != null) {
                long minutes = Math.max(1L, Duration.ofSeconds(s.eta().durationSeconds()).toMinutes());
                sb.append("Estimated arrival is in about ").append(minutes)
                        .append(" minutes (range ").append(s.eta().earliestArrivalAt())
                        .append(" to ").append(s.eta().latestArrivalAt()).append(").");
            } else {
                sb.append("ETA is currently unavailable because routing data or rider location is missing.");
            }
            return sb.toString();
        }

        DelayClassificationResult d = s.delayEvidence();
        sb.append("Delay classification: ").append(d.cause())
                .append(" (confidence ").append(String.format("%.2f", d.confidence())).append("). ");
        if (!d.evidence().isEmpty()) {
            sb.append("Evidence: ").append(d.evidence().get(0).observation());
        } else {
            sb.append("Insufficient evidence is available to determine a delay cause.");
        }
        return sb.toString();
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            return "{}";
        }
    }
}
