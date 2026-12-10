package com.engine.engine_server.engine;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

public record WorkflowStep(
		String key,
		String handler,
		@JsonProperty("dependsOn") @JsonAlias("dependson") List<String> dependsOn,
		Integer maxAttempts) {

	public WorkflowStep {
		dependsOn = dependsOn == null ? List.of() : List.copyOf(dependsOn);
	}

	public WorkflowStep(String key, String handler) {
		this(key, handler, List.of(), null);
	}

	public WorkflowStep(String key, String handler, List<String> dependsOn) {
		this(key, handler, dependsOn, null);
	}
}
