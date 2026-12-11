package com.engine.engine_server.engine;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GraphValidatorTests {

	private final GraphValidator validator = new GraphValidator();

	@Test
	void acceptsLinearChain() {
		WorkflowDefinition definition = new WorkflowDefinition("linear", List.of(
				new WorkflowStep("a", "log"),
				new WorkflowStep("b", "sleep", List.of("a")),
				new WorkflowStep("c", "flaky", List.of("b"))));

		assertDoesNotThrow(() -> validator.validate(definition));
	}

	@Test
	void acceptsOrderDiamondDag() {
		WorkflowDefinition definition = new WorkflowDefinition("order", List.of(
				new WorkflowStep("stock", "log"),
				new WorkflowStep("payment", "mock_payment"),
				new WorkflowStep("email", "log", List.of("stock", "payment"))));

		assertDoesNotThrow(() -> validator.validate(definition));
	}

	@Test
	void rejectsMissingAndEmptyStepLists() {
		assertValidationMessage(
				new WorkflowDefinition("missing", null),
				"at least one step");
		assertValidationMessage(
				new WorkflowDefinition("empty", List.of()),
				"at least one step");
	}

	@Test
	void rejectsBlankNamesKeysAndHandlers() {
		assertValidationMessage(
				new WorkflowDefinition(" ", List.of(new WorkflowStep("a", "log"))),
				"Workflow name must not be blank");
		assertValidationMessage(
				new WorkflowDefinition("blank-key", List.of(new WorkflowStep(" ", "log"))),
				"Step key must not be blank");
		assertValidationMessage(
				new WorkflowDefinition("blank-handler", List.of(new WorkflowStep("a", " "))),
				"Handler must not be blank");
	}

	@Test
	void rejectsDirectSelfDependency() {
		WorkflowDefinition definition = new WorkflowDefinition("self-cycle", List.of(
				new WorkflowStep("a", "log", List.of("a"))));

		assertValidationMessage(definition, "cycle");
	}

	@Test
	void rejectsMultiNodeCycle() {
		WorkflowDefinition definition = new WorkflowDefinition("multi-cycle", List.of(
				new WorkflowStep("a", "log", List.of("c")),
				new WorkflowStep("b", "log", List.of("a")),
				new WorkflowStep("c", "log", List.of("b"))));

		assertValidationMessage(definition, "cycle");
	}

	@Test
	void rejectsDuplicateStepKeys() {
		WorkflowDefinition definition = new WorkflowDefinition("duplicates", List.of(
				new WorkflowStep("a", "log"),
				new WorkflowStep("a", "sleep")));

		assertValidationMessage(definition, "Duplicate step key: a");
	}

	@Test
	void rejectsUnknownDependency() {
		WorkflowDefinition definition = new WorkflowDefinition("unknown-dependency", List.of(
				new WorkflowStep("a", "log"),
				new WorkflowStep("b", "log", List.of("missing"))));

		assertValidationMessage(definition, "Unknown dependency 'missing' for step: b");
	}

	@Test
	void rejectsUnknownHandler() {
		WorkflowDefinition definition = new WorkflowDefinition("unknown-handler", List.of(
				new WorkflowStep("a", "not_registered")));

		assertValidationMessage(definition, "Unknown handler 'not_registered' for step: a");
	}

	@Test
	void supportsConfigurableHandlerSet() {
		GraphValidator customValidator =
				new GraphValidator(Set.of("custom_handler"));
		WorkflowDefinition definition = new WorkflowDefinition("custom", List.of(
				new WorkflowStep("a", "custom_handler")));

		assertDoesNotThrow(() -> customValidator.validate(definition));
		assertValidationMessage(
				customValidator,
				new WorkflowDefinition("custom", List.of(
						new WorkflowStep("a", "log"))),
				"Unknown handler 'log' for step: a");
	}

	private void assertValidationMessage(WorkflowDefinition definition, String expectedText) {
		assertValidationMessage(validator, definition, expectedText);
	}

	private void assertValidationMessage(
			GraphValidator targetValidator,
			WorkflowDefinition definition,
			String expectedText) {
		InvalidWorkflowException exception =
				assertThrows(InvalidWorkflowException.class,
						() -> targetValidator.validate(definition));
		assertTrue(exception.getMessage().contains(expectedText),
				"Expected message to contain '" + expectedText + "', but was: "
						+ exception.getMessage());
	}
}
