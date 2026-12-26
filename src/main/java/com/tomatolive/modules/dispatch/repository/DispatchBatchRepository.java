package com.tomatolive.modules.dispatch.repository;

import com.tomatolive.modules.dispatch.domain.DispatchBatch;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface DispatchBatchRepository extends JpaRepository<DispatchBatch, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT b FROM DispatchBatch b JOIN FETCH b.primaryOrder JOIN FETCH b.secondaryOrder JOIN FETCH b.rider WHERE b.id = :id")
    Optional<DispatchBatch> findByIdForUpdate(@Param("id") UUID id);
}
