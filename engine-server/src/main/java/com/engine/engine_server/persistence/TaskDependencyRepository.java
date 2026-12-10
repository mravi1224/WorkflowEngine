package com.engine.engine_server.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

public interface TaskDependencyRepository
        extends JpaRepository<TaskDependencyEntity, TaskDependencyId> {
}
