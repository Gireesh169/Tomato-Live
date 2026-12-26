package com.tomatolive.modules.dispatch.repository;

import com.tomatolive.modules.dispatch.domain.RiderAssignment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AssignmentRepository extends JpaRepository<RiderAssignment, UUID> {

    @Query("SELECT a FROM RiderAssignment a WHERE a.order.id = :orderId AND a.status IN ('ASSIGNED', 'PICKED_UP')")
    Optional<RiderAssignment> findActiveByOrderId(@Param("orderId") UUID orderId);

    @Query("SELECT a FROM RiderAssignment a JOIN FETCH a.order WHERE a.rider.id = :riderId AND a.status IN ('ASSIGNED', 'PICKED_UP')")
    List<RiderAssignment> findActiveByRiderId(@Param("riderId") UUID riderId);

    @Query("""
            SELECT a FROM RiderAssignment a
            JOIN FETCH a.order o
            JOIN FETCH o.restaurant
            WHERE a.rider.id = :riderId
            ORDER BY a.assignedAt DESC
            """)
    List<RiderAssignment> findAllByRiderIdWithOrder(@Param("riderId") UUID riderId);

    Optional<RiderAssignment> findByDispatchOfferId(UUID dispatchOfferId);

    boolean existsByOrderIdAndStatusIn(UUID orderId, java.util.Collection<com.tomatolive.modules.dispatch.domain.RiderAssignmentStatus> statuses);
}
