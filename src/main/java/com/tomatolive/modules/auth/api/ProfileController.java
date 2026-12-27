package com.tomatolive.modules.auth.api;

import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.exception.AppException;
import com.tomatolive.modules.auth.domain.User;
import com.tomatolive.modules.auth.repository.UserRepository;
import com.tomatolive.modules.auth.security.AuthenticatedUser;
import com.tomatolive.modules.customer.domain.Customer;
import com.tomatolive.modules.customer.repository.CustomerRepository;
import com.tomatolive.modules.restaurant.domain.Restaurant;
import com.tomatolive.modules.restaurant.repository.RestaurantRepository;
import com.tomatolive.modules.rider.domain.Rider;
import com.tomatolive.modules.rider.repository.RiderRepository;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/me")
@Tag(name = "Profile", description = "Authenticated user actor profile IDs")
public class ProfileController {

    public record ActorProfileResponse(
            UUID userId,
            String email,
            String fullName,
            String role,
            UUID customerId,
            UUID restaurantId,
            UUID riderId
    ) {
    }

    private final UserRepository userRepository;
    private final CustomerRepository customerRepository;
    private final RestaurantRepository restaurantRepository;
    private final RiderRepository riderRepository;

    public ProfileController(
            UserRepository userRepository,
            CustomerRepository customerRepository,
            RestaurantRepository restaurantRepository,
            RiderRepository riderRepository) {
        this.userRepository = userRepository;
        this.customerRepository = customerRepository;
        this.restaurantRepository = restaurantRepository;
        this.riderRepository = riderRepository;
    }

    @GetMapping("/profile")
    @Operation(summary = "Get authenticated user details and linked role profile ID")
    public ResponseEntity<ActorProfileResponse> profile(@AuthenticationPrincipal AuthenticatedUser principal) {
        if (principal == null) {
            throw new AppException(HttpStatus.UNAUTHORIZED, ApiErrorCode.UNAUTHORIZED, "Authentication required");
        }
        User user = userRepository.findById(principal.id())
                .orElseThrow(() -> new AppException(HttpStatus.UNAUTHORIZED, ApiErrorCode.UNAUTHORIZED,
                        "User not found"));
        UUID customerId = null;
        UUID restaurantId = null;
        UUID riderId = null;

        // Resolve only the profile belonging to the authenticated role.
        // Looking up every actor type can fail when unrelated legacy data contains
        // duplicate restaurant ownership rows, preventing riders from loading GPS.
        switch (user.getRole()) {
            case CUSTOMER -> customerId = customerRepository.findByUserId(user.getId())
                    .map(Customer::getId).orElse(null);
            case RESTAURANT -> restaurantId = restaurantRepository.findByOwnerUserId(user.getId())
                    .map(Restaurant::getId).orElse(null);
            case RIDER -> riderId = riderRepository.findByUserId(user.getId())
                    .map(Rider::getId).orElse(null);
            case ADMIN -> {
                // Admin accounts do not require a customer, restaurant, or rider profile.
            }
        }

        return ResponseEntity.ok(new ActorProfileResponse(
                user.getId(), user.getEmail(), user.getFullName(), user.getRole().name(),
                customerId, restaurantId, riderId));
    }
}
