package com.engine.engine_server.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.UUID;

public interface WorkflowDefinitionRepository extends JpaRepository<WorkflowDefinitionEntity, UUID> {

    @Query("select coalesce(max(definition.version), 0) from WorkflowDefinitionEntity definition "
            + "where definition.name = :name")
    int findMaxVersionByName(@Param("name") String name);
}
