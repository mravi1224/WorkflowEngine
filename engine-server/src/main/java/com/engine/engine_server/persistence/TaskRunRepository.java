package com.engine.engine_server.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface TaskRunRepository extends JpaRepository<TaskRunEntity, UUID> {

    List<TaskRunEntity> findAllByRun_IdOrderByStepKeyAsc(UUID runId);
}
