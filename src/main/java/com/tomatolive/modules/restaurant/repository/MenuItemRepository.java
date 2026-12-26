package com.tomatolive.modules.restaurant.repository;

import com.tomatolive.modules.restaurant.domain.MenuItem;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface MenuItemRepository extends JpaRepository<MenuItem, UUID> {

    List<MenuItem> findByRestaurantIdAndAvailableTrueOrderByNameAsc(UUID restaurantId);

    List<MenuItem> findByRestaurantIdOrderByNameAsc(UUID restaurantId);

    List<MenuItem> findByRestaurantIdAndIdIn(UUID restaurantId, Collection<UUID> ids);

    Optional<MenuItem> findByIdAndRestaurantId(UUID id, UUID restaurantId);
}
