package com.engine.engine_server.persistence;

import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapsId;
import jakarta.persistence.Table;

@Entity
@Table(name = "task_dependency")
public class TaskDependencyEntity {

    @EmbeddedId
    private TaskDependencyId id;

    @MapsId("runId")
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "run_id", nullable = false)
    private WorkflowRunEntity run;

    public TaskDependencyId getId() {
        return id;
    }

    public void setId(TaskDependencyId id) {
        this.id = id;
    }

    public WorkflowRunEntity getRun() {
        return run;
    }

    public void setRun(WorkflowRunEntity run) {
        this.run = run;
    }
}
