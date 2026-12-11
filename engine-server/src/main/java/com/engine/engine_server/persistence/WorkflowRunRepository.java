package com.engine.engine_server.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface WorkflowRunRepository extends JpaRepository<WorkflowRunEntity, UUID> {

    List<WorkflowRunEntity> findAllByOrderByCreatedAtDesc();
}
