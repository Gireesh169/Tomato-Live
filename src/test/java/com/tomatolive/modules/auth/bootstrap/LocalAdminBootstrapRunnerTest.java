package com.tomatolive.modules.auth.bootstrap;

import com.tomatolive.modules.auth.domain.User;
import com.tomatolive.modules.auth.domain.UserRole;
import com.tomatolive.modules.auth.repository.UserRepository;
import com.tomatolive.modules.platform.service.AuditLogService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LocalAdminBootstrapRunnerTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private AuditLogService auditLogService;

    private final PasswordEncoder passwordEncoder = new BCryptPasswordEncoder(4);

    @Test
    void createsAdminUserWithBcryptHashWhenMissing() {
        String rawPassword = "StrongLocalAdminPassword1!";
        when(userRepository.findByEmailIgnoreCase("admin@tomato.local")).thenReturn(Optional.empty());
        when(userRepository.save(any(User.class))).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            ReflectionTestUtils.setField(u, "id", UUID.randomUUID());
            return u;
        });

        LocalAdminBootstrapRunner runner = new LocalAdminBootstrapRunner(
                userRepository, passwordEncoder, auditLogService,
                "Admin@Tomato.Local", rawPassword, "Dev Ops Admin");

        assertThat(runner.bootstrapIfMissing()).isTrue();

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(captor.capture());
        User saved = captor.getValue();
        assertThat(saved.getEmail()).isEqualTo("admin@tomato.local");
        assertThat(saved.getRole()).isEqualTo(UserRole.ADMIN);
        assertThat(saved.isEnabled()).isTrue();
        assertThat(saved.getPasswordHash()).isNotEqualTo(rawPassword);
        assertThat(passwordEncoder.matches(rawPassword, saved.getPasswordHash())).isTrue();
        verify(auditLogService).record(eq(saved), eq("ADMIN"), eq("ADMIN_BOOTSTRAP"),
                eq("USER"), eq(saved.getId()), eq("SUCCESS"), any());
    }

    @Test
    void skipsWhenAdminAlreadyExistsAndNeverResetsPassword() {
        User existingAdmin = new User("admin@tomato.local", passwordEncoder.encode("ExistingSecret123!"), "Admin", UserRole.ADMIN);
        when(userRepository.findByEmailIgnoreCase("admin@tomato.local")).thenReturn(Optional.of(existingAdmin));

        LocalAdminBootstrapRunner runner = new LocalAdminBootstrapRunner(
                userRepository, passwordEncoder, auditLogService,
                "admin@tomato.local", "AnotherStrongPassword1!", "Local Admin");

        assertThat(runner.bootstrapIfMissing()).isFalse();
        verify(userRepository, never()).save(any());
        verify(auditLogService, never()).record(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void refusesToPromoteExistingCustomerAccount() {
        User existingCustomer = new User("user@tomato.local", passwordEncoder.encode("CustomerSecret123!"), "User", UserRole.CUSTOMER);
        when(userRepository.findByEmailIgnoreCase("user@tomato.local")).thenReturn(Optional.of(existingCustomer));

        LocalAdminBootstrapRunner runner = new LocalAdminBootstrapRunner(
                userRepository, passwordEncoder, auditLogService,
                "user@tomato.local", "AnotherStrongPassword1!", "Local Admin");

        assertThatThrownBy(runner::bootstrapIfMissing)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("refusing to promote");
        verify(userRepository, never()).save(any());
    }

    @Test
    void rejectsWeakOrPlaceholderCredentialsWithoutLeakingPassword() {
        String weakSecret = "short123";
        LocalAdminBootstrapRunner runner = new LocalAdminBootstrapRunner(
                userRepository, passwordEncoder, auditLogService,
                "admin@tomato.local", weakSecret, "Local Admin");

        assertThatThrownBy(runner::bootstrapIfMissing)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ADMIN_BOOTSTRAP_PASSWORD")
                .hasMessageNotContaining(weakSecret);
    }
}
