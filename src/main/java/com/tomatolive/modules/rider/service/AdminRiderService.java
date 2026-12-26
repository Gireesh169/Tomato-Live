package com.tomatolive.modules.rider.service;

import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.exception.AppException;
import com.tomatolive.modules.auth.domain.User;
import com.tomatolive.modules.auth.domain.UserRole;
import com.tomatolive.modules.auth.repository.UserRepository;
import com.tomatolive.modules.rider.api.dto.AdminCreateRiderRequest;
import com.tomatolive.modules.rider.api.dto.AdminRiderResponse;
import com.tomatolive.modules.rider.domain.Rider;
import com.tomatolive.modules.rider.repository.RiderRepository;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;

@Service
public class AdminRiderService {
    private final UserRepository userRepository;
    private final RiderRepository riderRepository;
    private final PasswordEncoder passwordEncoder;

    public AdminRiderService(UserRepository userRepository, RiderRepository riderRepository,
                             PasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.riderRepository = riderRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @Transactional
    public AdminRiderResponse createRider(AdminCreateRiderRequest request) {
        String email = User.normalizeEmail(request.email());
        if (userRepository.existsByEmailIgnoreCase(email)) {
            throw new AppException(HttpStatus.CONFLICT, ApiErrorCode.EMAIL_ALREADY_EXISTS,
                    "An account with this email already exists");
        }
        String phone = request.phone().trim();
        if (riderRepository.existsByPhone(phone)) {
            throw new AppException(HttpStatus.CONFLICT, ApiErrorCode.VALIDATION_ERROR,
                    "A rider with this phone number already exists");
        }

        User user = userRepository.save(new User(email, passwordEncoder.encode(request.temporaryPassword()),
                request.fullName(), UserRole.RIDER));
        Rider rider = Rider.active(user, phone, request.vehicleType(), request.maxConcurrentOrders());
        rider.setVehiclePlate(request.vehiclePlate());
        return AdminRiderResponse.from(riderRepository.save(rider));
    }

    @Transactional(readOnly = true)
    public List<AdminRiderResponse> listRiders() {
        return riderRepository.findAll().stream().map(AdminRiderResponse::from).toList();
    }
}