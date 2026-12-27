package com.tomatolive.config;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProductionConfigValidatorTest {

    @Test
    void acceptsValidProductionConfiguration() {
        MockEnvironment env = new MockEnvironment()
                .withProperty("dummy", "1")
                .withProperty("AI_SUPPORT_INTERNAL_TOKEN", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa");
        env.setActiveProfiles("prod");

        ProductionConfigValidator validator = new ProductionConfigValidator(
                env,
                "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaq7r8",
                "whsec_verified_non_placeholder_secret",
                "Str0ngD!bPassw0rd!",
                "https://app.tomatolive.example.com",
                false);

        assertThat(validator.collectViolations()).isEmpty();
        validator.validate();
    }

    @Test
    void rejectsPlaceholdersShortJwtWildcardCorsAndEvalActorsInProd() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("prod");

        ProductionConfigValidator validator = new ProductionConfigValidator(
                env,
                "replace_with_short",
                "replace_with_secret",
                " ",
                "https://app.tomatolive.internal,*",
                true);

        List<String> violations = validator.collectViolations();
        assertThat(violations)
                .hasSize(6)
                .anyMatch(v -> v.contains("JWT_SECRET"))
                .anyMatch(v -> v.contains("PAYMENT_WEBHOOK_SECRET"))
                .anyMatch(v -> v.contains("DB_PASSWORD"))
                .anyMatch(v -> v.contains("CORS_ALLOWED_ORIGINS"))
                .anyMatch(v -> v.contains("EVAL_ACTORS_ENABLED"))
                .anyMatch(v -> v.contains("AI_SUPPORT_INTERNAL_TOKEN"));

        assertThatThrownBy(validator::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageNotContaining("replace_with_short")
                .hasMessageNotContaining("replace_with_secret");
    }

    @Test
    void allowsEvalActorsInStagingWhenOtherSecretsAreValid() {
        MockEnvironment env = new MockEnvironment()
                .withProperty("AI_SUPPORT_INTERNAL_TOKEN", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa");
        env.setActiveProfiles("staging");

        ProductionConfigValidator validator = new ProductionConfigValidator(
                env,
                "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaq7r8",
                "whsec_verified_non_placeholder_secret",
                "Str0ngD!bPassw0rd!",
                "https://staging.tomatolive.internal",
                true);

        assertThat(validator.collectViolations()).isEmpty();
    }

    @Test
    void allowsOnlyExplicitDemoProviderAndSimulationInDedicatedProductionDemoMode() {
        MockEnvironment env = new MockEnvironment()
                .withProperty("AI_SUPPORT_INTERNAL_TOKEN", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")
                .withProperty("app.demo-mode", "true")
                .withProperty("app.payments.dev-simulation-enabled", "true")
                .withProperty("app.payments.webhook.provider", "demo");
        env.setActiveProfiles("prod");

        ProductionConfigValidator validator = new ProductionConfigValidator(
                env,
                "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaq7r8",
                "whsec_verified_non_placeholder_secret",
                "Str0ngD!bPassw0rd!",
                "https://demo.tomatolive.example.com",
                false);
        assertThat(validator.collectViolations()).isEmpty();
    }

    @Test
    void rejectsDemoSimulationWithoutDedicatedDemoModeOrOnStaging() {
        for (String profile : List.of("prod", "staging")) {
            MockEnvironment env = new MockEnvironment()
                    .withProperty("AI_SUPPORT_INTERNAL_TOKEN", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")
                    .withProperty("app.payments.dev-simulation-enabled", "true")
                    .withProperty("app.payments.webhook.provider", "demo");
            env.setActiveProfiles(profile);

            ProductionConfigValidator validator = new ProductionConfigValidator(
                    env,
                    "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaq7r8",
                    "whsec_verified_non_placeholder_secret",
                    "Str0ngD!bPassw0rd!",
                    "https://demo.tomatolive.example.com",
                    false);
            assertThat(validator.collectViolations())
                    .anyMatch(v -> v.contains("APP_DEMO_MODE") || v.contains("PAYMENT_DEV_SIMULATION_ENABLED"));
        }
    }

    @Test
    void rejectsAdminBootstrapEnabledInProdAndStaging() {
        for (String profile : List.of("prod", "staging")) {
            MockEnvironment env = new MockEnvironment()
                    .withProperty("app.admin-bootstrap.enabled", "true")
                    .withProperty("AI_SUPPORT_INTERNAL_TOKEN", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa");
            env.setActiveProfiles(profile);

            ProductionConfigValidator validator = new ProductionConfigValidator(
                    env,
                    "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaq7r8",
                    "whsec_verified_non_placeholder_secret",
                    "Str0ngD!bPassw0rd!",
                    "https://staging.tomatolive.internal",
                    false);

            assertThat(validator.collectViolations())
                    .anyMatch(v -> v.contains("ADMIN_BOOTSTRAP_ENABLED"));
        }
    }
}
