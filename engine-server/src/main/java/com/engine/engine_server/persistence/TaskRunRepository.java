package com.engine.engine_server.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface TaskRunRepository extends JpaRepository<TaskRunEntity, UUID> {
}
