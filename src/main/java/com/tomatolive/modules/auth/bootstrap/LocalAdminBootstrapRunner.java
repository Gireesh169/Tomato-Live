package com.tomatolive.modules.auth.bootstrap;

import com.tomatolive.modules.auth.domain.User;
import com.tomatolive.modules.auth.domain.UserRole;
import com.tomatolive.modules.auth.repository.UserRepository;
import com.tomatolive.modules.platform.service.AuditLogService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.Optional;

/**
 * Local-development-only ADMIN account bootstrap runner.
 *
 * <p>Security guarantees:
 * <ul>
 *   <li>Disabled by default ({@code ADMIN_BOOTSTRAP_ENABLED=false}).</li>
 *   <li>Never registered when {@code prod} or {@code staging} profiles are active.</li>
 *   <li>Reads email, password, and full name strictly from environment variables.</li>
 *   <li>Hashes passwords with the configured BCrypt {@link PasswordEncoder}.</li>
 *   <li>Idempotent: never resets passwords or promotes existing non-ADMIN users.</li>
 *   <li>Never exposes passwords or creates any HTTP endpoint.</li>
 * </ul>
 */
@Component
@Profile("!prod & !staging")
@ConditionalOnProperty(prefix = "app.admin-bootstrap", name = "enabled", havingValue = "true", matchIfMissing = false)
public class LocalAdminBootstrapRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(LocalAdminBootstrapRunner.class);
    private static final int MIN_PASSWORD_LENGTH = 12;

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuditLogService auditLogService;
    private final String adminEmail;
    private final String adminPassword;
    private final String adminFullName;

    public LocalAdminBootstrapRunner(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            AuditLogService auditLogService,
            @Value("${app.admin-bootstrap.email:}") String adminEmail,
            @Value("${app.admin-bootstrap.password:}") String adminPassword,
            @Value("${app.admin-bootstrap.full-name:Local Admin}") String adminFullName) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.auditLogService = auditLogService;
        this.adminEmail = adminEmail;
        this.adminPassword = adminPassword;
        this.adminFullName = adminFullName;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        bootstrapIfMissing();
    }

    public boolean bootstrapIfMissing() {
        validateInputs();

        String normalizedEmail = User.normalizeEmail(adminEmail);
        Optional<User> existing = userRepository.findByEmailIgnoreCase(normalizedEmail);
        if (existing.isPresent()) {
            User existingUser = existing.get();
            if (existingUser.getRole() != UserRole.ADMIN) {
                throw new IllegalStateException(
                        "ADMIN_BOOTSTRAP_EMAIL already belongs to a non-ADMIN account; refusing to promote");
            }
            log.info("Local admin bootstrap skipped: ADMIN account already exists for email={}", normalizedEmail);
            return false;
        }

        String displayName = (adminFullName == null || adminFullName.isBlank()) ? "Local Admin" : adminFullName.trim();
        String passwordHash = passwordEncoder.encode(adminPassword);
        User admin = new User(normalizedEmail, passwordHash, displayName, UserRole.ADMIN);
        User saved = userRepository.save(admin);

        auditLogService.record(
                saved,
                saved.getRole().name(),
                "ADMIN_BOOTSTRAP",
                "USER",
                saved.getId(),
                "SUCCESS",
                Map.of("source", "local_env_bootstrap"));
        log.info("Local admin bootstrap created ADMIN user id={} email={}", saved.getId(), normalizedEmail);
        return true;
    }

    private void validateInputs() {
        if (isBlankOrPlaceholder(adminEmail) || !adminEmail.contains("@")) {
            throw new IllegalStateException("ADMIN_BOOTSTRAP_EMAIL must be set to a valid non-placeholder email");
        }
        if (isBlankOrPlaceholder(adminPassword) || adminPassword.trim().length() < MIN_PASSWORD_LENGTH) {
            throw new IllegalStateException(
                    "ADMIN_BOOTSTRAP_PASSWORD must be set to a non-placeholder value of at least 12 characters");
        }
    }

    private static boolean isBlankOrPlaceholder(String value) {
        if (value == null || value.isBlank()) {
            return true;
        }
        String lower = value.trim().toLowerCase();
        return lower.contains("replace_with") || lower.contains("changeme") || lower.contains("example");
    }
}
