package com.engine.engine_server.engine;

import java.util.List;

public record WorkflowDefinition(String name, List<WorkflowStep> steps) {

	public WorkflowDefinition {
		steps = steps == null ? null : List.copyOf(steps);
	}
}
