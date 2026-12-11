package com.engine.engine_server.engine;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;

public class GraphValidator {

	private static final Set<String> GUIDE_HANDLERS =
			Set.of("log", "sleep", "flaky", "mock_payment");

	private final Set<String> registeredHandlers;

	public GraphValidator() {
		this(GUIDE_HANDLERS);
	}

	public GraphValidator(Set<String> registeredHandlers) {
		if (registeredHandlers == null || registeredHandlers.isEmpty()) {
			throw new IllegalArgumentException("Registered handlers must not be empty");
		}
		this.registeredHandlers = Set.copyOf(registeredHandlers);
	}

	public void validate(WorkflowDefinition definition) {
		if (definition == null) {
			throw new InvalidWorkflowException("Workflow definition must not be null");
		}
		if (definition.name() == null || definition.name().isBlank()) {
			throw new InvalidWorkflowException("Workflow name must not be blank");
		}

		List<WorkflowStep> steps = definition.steps();
		if (steps == null || steps.isEmpty()) {
			throw new InvalidWorkflowException("Workflow must contain at least one step");
		}

		Map<String, WorkflowStep> stepsByKey = new LinkedHashMap<>();
		for (WorkflowStep step : steps) {
			if (step == null) {
				throw new InvalidWorkflowException("Workflow contains a null step");
			}
			String key = step.key();
			if (key == null || key.isBlank()) {
				throw new InvalidWorkflowException("Step key must not be blank");
			}
			if (stepsByKey.containsKey(key)) {
				throw new InvalidWorkflowException("Duplicate step key: " + key);
			}
			stepsByKey.put(key, step);

			String handler = step.handler();
			if (handler == null || handler.isBlank()) {
				throw new InvalidWorkflowException("Handler must not be blank for step: " + key);
			}
			if (!registeredHandlers.contains(handler)) {
				throw new InvalidWorkflowException(
						"Unknown handler '" + handler + "' for step: " + key);
			}
		}

		Map<String, Set<String>> dependenciesByKey = new HashMap<>();
		Map<String, List<String>> dependentsByKey = new HashMap<>();
		for (String key : stepsByKey.keySet()) {
			dependenciesByKey.put(key, new HashSet<>());
			dependentsByKey.put(key, new ArrayList<>());
		}

		for (WorkflowStep step : steps) {
			Set<String> dependencies = dependenciesByKey.get(step.key());
			for (String dependency : step.dependsOn()) {
				if (dependency == null || dependency.isBlank()) {
					throw new InvalidWorkflowException(
							"Step '" + step.key() + "' contains a blank dependency");
				}
				if (!stepsByKey.containsKey(dependency)) {
					throw new InvalidWorkflowException(
							"Unknown dependency '" + dependency + "' for step: " + step.key());
				}
				if (dependencies.add(dependency)) {
					dependentsByKey.get(dependency).add(step.key());
				}
			}
		}

		Queue<String> ready = new ArrayDeque<>();
		Map<String, Integer> indegree = new HashMap<>();
		for (String key : stepsByKey.keySet()) {
			int count = dependenciesByKey.get(key).size();
			indegree.put(key, count);
			if (count == 0) {
				ready.add(key);
			}
		}

		int visited = 0;
		while (!ready.isEmpty()) {
			String key = ready.remove();
			visited++;
			for (String dependent : dependentsByKey.get(key)) {
				int remaining = indegree.get(dependent) - 1;
				indegree.put(dependent, remaining);
				if (remaining == 0) {
					ready.add(dependent);
				}
			}
		}

		if (visited != stepsByKey.size()) {
			throw new InvalidWorkflowException("Workflow graph contains a cycle");
		}
	}
}
