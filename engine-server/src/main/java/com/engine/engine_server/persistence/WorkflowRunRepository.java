package com.engine.engine_server.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.EntityGraph;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface WorkflowRunRepository extends JpaRepository<WorkflowRunEntity, UUID> {
    @EntityGraph(attributePaths = "definition")
    List<WorkflowRunEntity> findTop50ByOrderByCreatedAtDesc();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select run from WorkflowRunEntity run where run.id = :id")
    Optional<WorkflowRunEntity> findLockedById(@org.springframework.data.repository.query.Param("id") UUID id);
}
