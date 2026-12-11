package com.engine.engine_server.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import com.engine.engine_server.engine.TaskStatus;

public interface TaskRunRepository extends JpaRepository<TaskRunEntity, UUID> {

    List<TaskRunEntity> findAllByRun_IdOrderByStepKeyAsc(UUID runId);

    TaskRunEntity findFirstByStatusAndNextRunAtLessThanEqualOrderByNextRunAtAscIdAsc(
            TaskStatus status, Instant nextRunAt);

    List<TaskRunEntity> findAllByRun_IdAndStatus(UUID runId, TaskStatus status);
}
