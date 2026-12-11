package com.engine.engine_server.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface TaskDependencyRepository
        extends JpaRepository<TaskDependencyEntity, TaskDependencyId> {

    @Query("select dependency from TaskDependencyEntity dependency "
            + "where dependency.id.runId = :runId "
            + "order by dependency.id.stepKey, dependency.id.dependsOn")
    List<TaskDependencyEntity> findAllByRunId(@Param("runId") UUID runId);
}
