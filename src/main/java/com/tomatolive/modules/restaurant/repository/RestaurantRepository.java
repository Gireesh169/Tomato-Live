package com.tomatolive.modules.restaurant.repository;

import com.tomatolive.modules.restaurant.domain.Restaurant;
import com.tomatolive.modules.restaurant.domain.RestaurantStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RestaurantRepository extends JpaRepository<Restaurant, UUID> {

    Optional<Restaurant> findByOwnerUserId(UUID ownerUserId);

    List<Restaurant> findByStatusOrderByNameAsc(RestaurantStatus status);

    List<Restaurant> findAllByOrderByNameAsc();

    boolean existsBySlug(String slug);

    boolean existsBySlugAndIdNot(String slug, UUID id);

    @Query("""
            SELECT r FROM Restaurant r
            WHERE (:status IS NULL OR r.status = :status)
              AND (:pattern IS NULL
                   OR LOWER(r.name) LIKE :pattern
                   OR LOWER(r.city) LIKE :pattern
                   OR LOWER(r.slug) LIKE :pattern
                   OR LOWER(COALESCE(r.email, '')) LIKE :pattern)
            ORDER BY r.name ASC
            """)
    List<Restaurant> searchAll(@Param("pattern") String pattern, @Param("status") RestaurantStatus status);
}
