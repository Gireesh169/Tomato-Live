package com.tomatolive.modules.rider.service;

import com.tomatolive.modules.auth.domain.User;
import com.tomatolive.modules.auth.domain.UserRole;
import com.tomatolive.modules.auth.repository.UserRepository;
import com.tomatolive.modules.rider.api.dto.AdminCreateRiderRequest;
import com.tomatolive.modules.rider.domain.VehicleType;
import com.tomatolive.modules.rider.repository.RiderRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AdminRiderServiceTest {
    @Mock UserRepository userRepository;
    @Mock RiderRepository riderRepository;
    @Mock PasswordEncoder passwordEncoder;
    @InjectMocks AdminRiderService service;

    @Test
    void createsRiderRoleAccountAndLinkedProfileWithHashedPassword() {
        when(userRepository.existsByEmailIgnoreCase("rider@example.com")).thenReturn(false);
        when(riderRepository.existsByPhone("+919876543210")).thenReturn(false);
        when(passwordEncoder.encode("RiderPass123")).thenReturn("$2a$12$hashed");
        when(userRepository.save(any(User.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(riderRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        var response = service.createRider(new AdminCreateRiderRequest(
                "Rider@Example.com", "RiderPass123", "Test Rider", "+919876543210",
                VehicleType.MOTORCYCLE, "AP01AB1234", (short) 1));

        ArgumentCaptor<User> userCaptor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(userCaptor.capture());
        User savedUser = userCaptor.getValue();
        assertThat(savedUser.getRole()).isEqualTo(UserRole.RIDER);
        assertThat(savedUser.getEmail()).isEqualTo("rider@example.com");
        assertThat(savedUser.getPasswordHash()).isEqualTo("$2a$12$hashed");
        verify(passwordEncoder).encode("RiderPass123");
        verify(riderRepository).save(any());
        assertThat(response.email()).isEqualTo("rider@example.com");
        assertThat(response.vehiclePlate()).isEqualTo("AP01AB1234");
        assertThat(response.onboardingStatus()).isEqualTo("ACTIVE");
    }

    @Test
    void rejectsExistingEmailBeforeCreatingRider() {
        when(userRepository.existsByEmailIgnoreCase("rider@example.com")).thenReturn(true);
        var request = new AdminCreateRiderRequest("rider@example.com", "RiderPass123",
                "Test Rider", "+919876543210", VehicleType.SCOOTER, null, (short) 1);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.createRider(request))
                .isInstanceOf(com.tomatolive.common.exception.AppException.class);
        verify(userRepository, never()).save(any());
        verify(riderRepository, never()).save(any());
    }

    @Test
    void rejectsDuplicatePhoneBeforeCreatingUser() {
        when(userRepository.existsByEmailIgnoreCase("rider@example.com")).thenReturn(false);
        when(riderRepository.existsByPhone("+919876543210")).thenReturn(true);
        var request = new AdminCreateRiderRequest("rider@example.com", "RiderPass123",
                "Test Rider", "+919876543210", VehicleType.SCOOTER, null, (short) 1);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.createRider(request))
                .isInstanceOf(com.tomatolive.common.exception.AppException.class);
        verify(userRepository, never()).save(any());
    }
}
