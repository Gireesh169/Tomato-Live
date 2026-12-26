package com.tomatolive.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import java.util.ArrayList;
import java.util.List;

/**
 * Fails fast during startup in staging/production when mandatory security or
 * environment variables are missing, blank, or still set to example placeholders.
 * Never logs or includes secret values in error messages.
 */
@Component
@Profile({"prod", "staging"})
public class ProductionConfigValidator {

    private final Environment environment;
    private final String jwtSecret;
    private final String paymentWebhookSecret;
    private final String dbPassword;
    private final String corsAllowedOrigins;
    private final boolean evalActorsEnabled;

    public ProductionConfigValidator(
            Environment environment,
            @Value("${app.security.jwt.secret:}") String jwtSecret,
            @Value("${app.payments.webhook.secret:}") String paymentWebhookSecret,
            @Value("${spring.datasource.password:}") String dbPassword,
            @Value("${app.security.cors.allowed-origins:}") String corsAllowedOrigins,
            @Value("${app.eval.actors-enabled:false}") boolean evalActorsEnabled) {
        this.environment = environment;
        this.jwtSecret = jwtSecret;
        this.paymentWebhookSecret = paymentWebhookSecret;
        this.dbPassword = dbPassword;
        this.corsAllowedOrigins = corsAllowedOrigins;
        this.evalActorsEnabled = evalActorsEnabled;
    }

    @PostConstruct
    public void validate() {
        List<String> violations = collectViolations();
        if (!violations.isEmpty()) {
            throw new IllegalStateException(
                    "Invalid staging/production configuration: " + String.join("; ", violations));
        }
    }

    List<String> collectViolations() {
        List<String> violations = new ArrayList<>();
        boolean isProd = environment.acceptsProfiles(Profiles.of("prod"));

        if (isBlankOrPlaceholder(jwtSecret) || jwtSecret.trim().length() < 32) {
            violations.add("JWT_SECRET must be set to a non-placeholder value of at least 32 characters");
        }
        if (isBlankOrPlaceholder(paymentWebhookSecret) || paymentWebhookSecret.trim().length() < 16) {
            violations.add("PAYMENT_WEBHOOK_SECRET must be set to a non-placeholder value of at least 16 characters");
        }
        if (isBlankOrPlaceholder(dbPassword)) {
            violations.add("DB_PASSWORD must be set and non-placeholder");
        }
        if (corsAllowedOrigins == null || corsAllowedOrigins.isBlank()) {
            violations.add("CORS_ALLOWED_ORIGINS must list explicit trusted origin(s)");
        } else {
            for (String origin : corsAllowedOrigins.split(",")) {
                if ("*".equals(origin.trim())) {
                    violations.add("CORS_ALLOWED_ORIGINS must not contain wildcard '*'");
                    break;
                }
            }
        }
        if (isProd && evalActorsEnabled) {
            violations.add("EVAL_ACTORS_ENABLED must remain false in production");
        }
        boolean adminBootstrapEnabled = Boolean.TRUE.equals(
                environment.getProperty("app.admin-bootstrap.enabled", Boolean.class, false));
        if (adminBootstrapEnabled) {
            violations.add("ADMIN_BOOTSTRAP_ENABLED must remain false in staging and production");
        }
        String rzpKeyId = environment.getProperty("app.payments.razorpay.key-id", "");
        String rzpKeySecret = environment.getProperty("app.payments.razorpay.key-secret", "");
        String rzpMode = environment.getProperty("app.payments.razorpay.mode", "test");
        boolean hasRzpId = !rzpKeyId.isBlank();
        boolean hasRzpSecret = !rzpKeySecret.isBlank();
        if (hasRzpId != hasRzpSecret) {
            violations.add("RAZORPAY_KEY_ID and RAZORPAY_KEY_SECRET must both be set or both be blank");
        }
        if (isProd && hasRzpId && ("test".equalsIgnoreCase(rzpMode) || rzpKeyId.startsWith("rzp_test_"))) {
            violations.add("Razorpay test mode/test keys must not be used in production");
        }
        return violations;
    }

    private static boolean isBlankOrPlaceholder(String value) {
        if (value == null || value.isBlank()) {
            return true;
        }
        String lower = value.trim().toLowerCase();
        return lower.contains("replace_with") || lower.contains("changeme") || lower.contains("example");
    }
}
