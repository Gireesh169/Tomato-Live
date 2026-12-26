package com.tomatolive.modules.order.repository;

import com.tomatolive.modules.order.domain.Order;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OrderRepository extends JpaRepository<Order, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM Order o WHERE o.id = :id")
    Optional<Order> findByIdForUpdate(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM Order o JOIN FETCH o.restaurant WHERE o.id = :id")
    Optional<Order> findByIdWithRestaurantForUpdate(@Param("id") UUID id);

    @Query("SELECT o FROM Order o JOIN FETCH o.customer c JOIN FETCH c.user JOIN FETCH o.restaurant WHERE o.id = :id")
    Optional<Order> findTrackingViewById(@Param("id") UUID id);

    @Query("SELECT o FROM Order o JOIN FETCH o.customer c JOIN FETCH c.user JOIN FETCH o.restaurant r JOIN FETCH r.ownerUser WHERE o.id = :id")
    Optional<Order> findDetailedById(@Param("id") UUID id);

    List<Order> findByCustomerIdOrderByCreatedAtDesc(UUID customerId);

    List<Order> findByRestaurantIdOrderByCreatedAtDesc(UUID restaurantId);

    Page<Order> findAllByOrderByCreatedAtDesc(Pageable pageable);
}
