package com.tomatolive.modules.dispatch.api;

import com.tomatolive.common.api.ApiErrorCode;
import com.tomatolive.common.exception.AppException;
import com.tomatolive.modules.auth.api.AuthorizationGuards;
import com.tomatolive.modules.auth.security.AuthenticatedUser;
import com.tomatolive.modules.dispatch.domain.RiderAssignment;
import com.tomatolive.modules.dispatch.repository.AssignmentRepository;
import com.tomatolive.modules.order.domain.Order;
import com.tomatolive.modules.restaurant.domain.Restaurant;
import com.tomatolive.modules.rider.domain.Rider;
import com.tomatolive.modules.rider.repository.RiderRepository;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/riders/{id}/assignments")
@Tag(name = "Rider Assignments", description = "Active and historical deliveries assigned to a rider")
public class RiderAssignmentController {

    public record RiderAssignmentSummary(
            UUID assignmentId,
            UUID orderId,
            String orderNumber,
            String assignmentStatus,
            String orderStatus,
            String restaurantName,
            String restaurantAddress,
            double restaurantLatitude,
            double restaurantLongitude,
            String deliveryAddressLine,
            String deliveryCity,
            String deliveryPostalCode,
            double deliveryLatitude,
            double deliveryLongitude,
            String customerNotes,
            String currency,
            BigDecimal total,
            Instant assignedAt,
            Instant pickedUpAt,
            Instant completedAt
    ) {
        static RiderAssignmentSummary from(RiderAssignment a) {
            Order o = a.getOrder();
            Restaurant r = o.getRestaurant();
            return new RiderAssignmentSummary(
                    a.getId(),
                    o.getId(),
                    o.getOrderNumber(),
                    a.getStatus().name(),
                    o.getStatus().toContractStatus(),
                    r.getName(),
                    r.getAddressLine() + ", " + r.getCity(),
                    r.getLatitude(),
                    r.getLongitude(),
                    o.getDeliveryAddressLine(),
                    o.getDeliveryCity(),
                    o.getDeliveryPostalCode(),
                    o.getDeliveryLatitude(),
                    o.getDeliveryLongitude(),
                    o.getCustomerNotes(),
                    o.getCurrency() == null ? null : o.getCurrency().trim(),
                    o.getTotalAmount(),
                    a.getAssignedAt(),
                    a.getPickedUpAt(),
                    a.getCompletedAt());
        }
    }

    private final RiderRepository riderRepository;
    private final AssignmentRepository assignmentRepository;
    private final AuthorizationGuards authorizationGuards;

    public RiderAssignmentController(
            RiderRepository riderRepository,
            AssignmentRepository assignmentRepository,
            AuthorizationGuards authorizationGuards) {
        this.riderRepository = riderRepository;
        this.assignmentRepository = assignmentRepository;
        this.authorizationGuards = authorizationGuards;
    }

    @GetMapping
    @Transactional(readOnly = true)
    @Operation(summary = "List active and historical delivery assignments for the authenticated rider")
    public ResponseEntity<List<RiderAssignmentSummary>> listAssignments(
            @PathVariable("id") UUID riderId,
            @AuthenticationPrincipal AuthenticatedUser currentUser) {
        Rider rider = riderRepository.findById(riderId)
                .orElseThrow(() -> new AppException(HttpStatus.NOT_FOUND, ApiErrorCode.RIDER_NOT_FOUND,
                        "Rider not found"));
        authorizationGuards.assertRiderOfferAccess(currentUser, rider.getUser().getId());
        return ResponseEntity.ok(
                assignmentRepository.findAllByRiderIdWithOrder(riderId).stream()
                        .map(RiderAssignmentSummary::from)
                        .toList());
    }
}
