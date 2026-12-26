package com.tomatolive.modules.order.repository;

import com.tomatolive.modules.order.domain.OrderEvent;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface OrderEventRepository extends JpaRepository<OrderEvent, UUID> {

    List<OrderEvent> findByOrderIdOrderByOccurredAtAsc(UUID orderId);
}
