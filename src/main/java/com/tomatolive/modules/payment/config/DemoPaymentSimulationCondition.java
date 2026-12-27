package com.tomatolive.modules.payment.config;

import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.env.Profiles;
import org.springframework.core.type.AnnotatedTypeMetadata;

/**
 * Enables the signed simulator in local development, or in a deliberately
 * configured production demo deployment. It is never enabled in staging.
 */
public class DemoPaymentSimulationCondition implements Condition {

    @Override
    public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
        var environment = context.getEnvironment();
        boolean simulationEnabled = environment.getProperty(
                "app.payments.dev-simulation-enabled", Boolean.class, false);
        if (!simulationEnabled) {
            return false;
        }

        boolean staging = environment.acceptsProfiles(Profiles.of("staging"));
        if (staging) {
            return false;
        }

        boolean production = environment.acceptsProfiles(Profiles.of("prod"));
        if (!production) {
            return true;
        }

        boolean dedicatedDemo = environment.getProperty("app.demo-mode", Boolean.class, false);
        String provider = environment.getProperty("app.payments.webhook.provider", "");
        return dedicatedDemo && "demo".equalsIgnoreCase(provider.trim());
    }
}
