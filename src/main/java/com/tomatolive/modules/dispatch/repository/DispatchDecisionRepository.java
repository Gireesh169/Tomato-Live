package com.tomatolive.modules.dispatch.repository;

import com.tomatolive.modules.dispatch.domain.DispatchDecision;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface DispatchDecisionRepository extends JpaRepository<DispatchDecision, UUID> {

    List<DispatchDecision> findByOrderIdOrderByDecidedAtDesc(UUID orderId);
}
