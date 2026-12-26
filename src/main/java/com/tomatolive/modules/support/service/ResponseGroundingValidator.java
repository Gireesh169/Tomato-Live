package com.tomatolive.modules.support.service;

import com.tomatolive.modules.order.domain.OrderStatus;
import com.tomatolive.modules.support.model.DelayCause;
import com.tomatolive.modules.support.model.SupportToolSnapshot;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Verifies AI-generated responses do not fabricate claims contradicting actual tool evidence.
 */
@Component
public class ResponseGroundingValidator {

    private static final Pattern INVENTED_ETA_MINUTES =
            Pattern.compile("\\b\\d{1,3}\\s*(min|mins|minute|minutes)\\b.*\\b(eta|arrive|arrival|away)\\b|"
                    + "\\b(eta|arrive|arrival|away)\\b.*\\b\\d{1,3}\\s*(min|mins|minute|minutes)\\b",
                    Pattern.CASE_INSENSITIVE);

    public boolean isGrounded(String answer, SupportToolSnapshot snapshot) {
        if (answer == null || answer.isBlank()) {
            return false;
        }
        String lower = answer.toLowerCase(Locale.ROOT);

        // Reject fabricated "delivered" claim when order is NOT delivered.
        if (!OrderStatus.DELIVERED.name().equals(snapshot.orderStatus().status())
                && (lower.contains("has been delivered") || lower.contains("was delivered"))) {
            return false;
        }

        // Reject invented ETA minute claims when ETA is unavailable.
        if ((snapshot.eta() == null || !"AVAILABLE".equals(snapshot.eta().status()))
                && INVENTED_ETA_MINUTES.matcher(lower).find()) {
            return false;
        }

        // Reject fabricated "traffic" claim unless classified as ROUTE_CONGESTION.
        if (snapshot.delayEvidence() != null
                && snapshot.delayEvidence().cause() != DelayCause.ROUTE_CONGESTION
                && (lower.contains("heavy traffic") || lower.contains("traffic jam"))) {
            return false;
        }

        // Reject fabricated live rider location claim when location is unavailable.
        if ((snapshot.riderLocation() == null || !snapshot.riderLocation().available())
                && (lower.contains("rider is currently at") || lower.contains("currently located at"))) {
            return false;
        }

        return true;
    }
}
