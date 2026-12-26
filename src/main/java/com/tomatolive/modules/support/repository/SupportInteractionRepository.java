package com.tomatolive.modules.support.repository;

import com.tomatolive.modules.support.domain.SupportInteraction;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface SupportInteractionRepository extends JpaRepository<SupportInteraction, UUID> {
}
