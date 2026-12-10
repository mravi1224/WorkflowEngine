package com.engine.engine_server.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;

@Embeddable
public class TaskDependencyId implements Serializable {

    @Column(name = "run_id", nullable = false, columnDefinition = "uuid")
    private UUID runId;

    @Column(name = "step_key", nullable = false, columnDefinition = "text")
    private String stepKey;

    @Column(name = "depends_on", nullable = false, columnDefinition = "text")
    private String dependsOn;

    public TaskDependencyId() {
    }

    public TaskDependencyId(UUID runId, String stepKey, String dependsOn) {
        this.runId = runId;
        this.stepKey = stepKey;
        this.dependsOn = dependsOn;
    }

    public UUID getRunId() {
        return runId;
    }

    public void setRunId(UUID runId) {
        this.runId = runId;
    }

    public String getStepKey() {
        return stepKey;
    }

    public void setStepKey(String stepKey) {
        this.stepKey = stepKey;
    }

    public String getDependsOn() {
        return dependsOn;
    }

    public void setDependsOn(String dependsOn) {
        this.dependsOn = dependsOn;
    }

    @Override
    public boolean equals(Object object) {
        if (this == object) {
            return true;
        }
        if (!(object instanceof TaskDependencyId that)) {
            return false;
        }
        return Objects.equals(runId, that.runId)
                && Objects.equals(stepKey, that.stepKey)
                && Objects.equals(dependsOn, that.dependsOn);
    }

    @Override
    public int hashCode() {
        return Objects.hash(runId, stepKey, dependsOn);
    }
}
