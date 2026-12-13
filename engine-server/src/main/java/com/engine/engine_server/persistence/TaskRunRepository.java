package com.engine.engine_server.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import com.engine.engine_server.engine.TaskStatus;

public interface TaskRunRepository extends JpaRepository<TaskRunEntity, UUID> {

    List<TaskRunEntity> findAllByRun_IdOrderByStepKeyAsc(UUID runId);

    TaskRunEntity findFirstByStatusAndNextRunAtLessThanEqualOrderByNextRunAtAscIdAsc(
            TaskStatus status, Instant nextRunAt);

    List<TaskRunEntity> findAllByRun_IdAndStatus(UUID runId, TaskStatus status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from TaskRunEntity t where t.id = :id and t.status = :status "
            + "and t.leaseOwner = :owner and t.attempt = :attempt")
    Optional<TaskRunEntity> findOwnedForUpdate(
            @Param("id") UUID id,
            @Param("status") TaskStatus status,
            @Param("owner") String owner,
            @Param("attempt") int attempt);
}
