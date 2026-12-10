# Engine Graph Validation Documentation

## Overview

This document describes Step 1.1 of the WorkflowEngine project: workflow graph models, validation, and JUnit 5 tests.

The implemented scope is limited to the `com.engine.engine_server.engine` package. It does not include database migrations, JPA entities, repositories, REST endpoints, handlers, scheduled loops, or worker logic.

## Package structure

```text
engine-server/
|-- pom.xml
|-- src/
|   |-- main/
|   |   |-- java/com/engine/engine_server/
|   |   |   |-- EngineServerApplication.java
|   |   |   `-- engine/
|   |   |       |-- GraphValidator.java
|   |   |       |-- InvalidWorkflowException.java
|   |   |       |-- WorkflowDefinition.java
|   |   |       `-- WorkflowStep.java
|   |   `-- resources/
|   |       `-- application.properties
|   `-- test/
|       `-- java/com/engine/engine_server/
|           |-- EngineServerApplicationTests.java
|           `-- engine/
|               `-- GraphValidatorTests.java
`-- docs/
    |-- GUIDE.md
    |-- PROGRESS.md
    `-- ENGINE_VALIDATION.md
```

## Implemented files

### `engine/WorkflowDefinition.java`

This file defines the workflow-level immutable model as a Java record:

```java
record WorkflowDefinition(String name, List<WorkflowStep> steps)
```

- `name` identifies the workflow definition.
- `steps` contains all workflow steps.
- The compact constructor:
  - keeps `null` as `null`;
  - converts a non-null list into an immutable copy with `List.copyOf`.

The null-preserving behavior allows `GraphValidator` to reject a missing step list with a clear validation error instead of failing during model construction.

### `engine/WorkflowStep.java`

This file defines an individual workflow step as a Java record:

```java
record WorkflowStep(
    String key,
    String handler,
    List<String> dependsOn,
    Integer maxAttempts)
```

Fields:

- `key`: unique identifier for the step.
- `handler`: name of the handler that executes the step.
- `dependsOn`: list of parent step keys. It defaults to an empty immutable list.
- `maxAttempts`: optional attempt limit.

JSON naming support:

- `@JsonProperty("dependsOn")` defines the standard property name.
- `@JsonAlias("dependson")` additionally accepts the lowercase example variant.

The record constructors allow test code and future Java code to create a step using:

- key and handler only;
- key, handler, and dependencies;
- all four fields.

When `dependsOn` is `null`, the compact constructor replaces it with `List.of()`. Non-null lists are copied so the model cannot be modified through a mutable input list.

### `engine/InvalidWorkflowException.java`

This unchecked exception represents graph validation failure:

```java
class InvalidWorkflowException extends RuntimeException
```

It is separate from Java-level configuration or programming errors. It can later be caught by an API layer and mapped to an HTTP 400 response.

Example messages include:

- `Workflow must contain at least one step`
- `Duplicate step key: a`
- `Unknown dependency 'missing' for step: b`
- `Unknown handler 'not_registered' for step: a`
- `Workflow graph contains a cycle`

### `engine/GraphValidator.java`

`GraphValidator` validates workflow structure and graph topology.

#### Default handlers

The default handler set is:

```text
log
sleep
flaky
mock_payment
```

These names match the demo handlers in `docs/GUIDE.md`.

#### Configurable handlers

The constructor with a `Set<String>` allows a caller to register a different or additional handler set:

```java
new GraphValidator(Set.of("custom_handler"))
```

The set is copied as immutable state. Passing `null` or an empty set throws `IllegalArgumentException`, because validation cannot operate without a handler registry.

#### Validation sequence

The validator checks in the following order:

1. The workflow definition must not be `null`.
2. The step list must exist and contain at least one step.
3. Each step must not be `null`.
4. Each step key must be non-null and non-blank.
5. Step keys must be unique.
6. Each handler must be non-null and non-blank.
7. Each handler must exist in the registered handler set.
8. Every dependency must be non-null and non-blank.
9. Every dependency must refer to an existing step key.
10. Kahn's algorithm must visit every step; otherwise the graph contains a cycle.

Validation stops at the first detected error.

#### Duplicate dependency handling

Dependencies are stored in a `Set<String>` for each step. Repeating the same dependency in a step's list does not create duplicate graph edges or incorrectly increase indegree.

#### Kahn's algorithm

The graph is represented as:

- `dependenciesByKey`: direct parent dependencies for each step;
- `dependentsByKey`: child steps for each parent;
- `indegree`: number of unresolved dependencies for each step.

The algorithm:

1. Creates an indegree for every step.
2. Adds every step with indegree zero to a queue.
3. Removes a step from the queue and increments the visited count.
4. For every child of the removed step, decreases the child's indegree.
5. When a child's indegree reaches zero, adds that child to the queue.
6. Compares visited count with step count.

If the visited count is lower than the number of steps, at least one cycle remains, so validation throws `InvalidWorkflowException`.

The algorithm uses `O(V + E)` time, where `V` is the number of steps and `E` is the number of dependency edges.

## JUnit 5 test file

### `GraphValidatorTests.java`

The test class uses the default `GraphValidator` instance for normal cases and JUnit 5 assertions.

Helper methods:

- `assertValidationMessage(WorkflowDefinition, String)` uses the default validator.
- `assertValidationMessage(GraphValidator, WorkflowDefinition, String)` uses a custom validator and verifies both exception type and message content.

The tests currently run through Spring Boot's Maven test infrastructure and JUnit 5.

## Test cases

### 1. Accepts a linear chain

Creates:

```text
a -> b -> c
```

Each step depends on the preceding step:

- `a`: `log`
- `b`: `sleep`, depends on `a`
- `c`: `flaky`, depends on `b`

Expected result: validation completes with no exception.

### 2. Accepts the `order` diamond DAG

Creates the guide's workflow shape:

```text
stock     payment
   \       /
       email
```

Definition:

- `stock`: `log`
- `payment`: `mock_payment`
- `email`: `log`, depends on `stock` and `payment`

Expected result: validation completes with no exception.

### 3. Rejects missing and empty step lists

Covers both:

- a `null` step list;
- an explicitly empty list.

Both should throw `InvalidWorkflowException` with a message containing `at least one step`.

### 4. Rejects direct self-dependency

Creates:

```text
a -> a
```

Expected result: `InvalidWorkflowException` with a message containing `cycle`.

### 5. Rejects a multi-node cycle

Creates:

```text
a -> b -> c -> a
```

The dependency declarations are:

- `a` depends on `c`;
- `b` depends on `a`;
- `c` depends on `b`.

Expected result: `InvalidWorkflowException` with a message containing `cycle`.

### 6. Rejects duplicate step keys

Creates two different steps with key `a`.

Expected result: `InvalidWorkflowException` with:

```text
Duplicate step key: a
```

The duplicate is detected before dependency and topological checks.

### 7. Rejects an unknown dependency

Creates step `b` with dependency `missing`, but no step named `missing`.

Expected result: `InvalidWorkflowException` with:

```text
Unknown dependency 'missing' for step: b
```

### 8. Rejects an unknown handler

Creates step `a` with handler `not_registered`.

Expected result: `InvalidWorkflowException` with:

```text
Unknown handler 'not_registered' for step: a
```

### 9. Supports configurable handler sets

Creates a custom validator containing only `custom_handler`.

Checks:

- `custom_handler` is accepted.
- The default guide handler `log` is rejected under the custom registry.

This demonstrates that graph validation can use a configurable set instead of being permanently hard-coded to the guide handlers.

## Supporting project files

### `EngineServerApplication.java`

This is the Spring Boot application entry point:

- annotated with `@SpringBootApplication`;
- calls `SpringApplication.run` from `main`.

It does not contain graph-validation, REST, persistence, or worker logic.

### `EngineServerApplicationTests.java`

This is the default Spring Boot context test:

- loads the application context;
- does not currently validate graph behavior;
- can fail startup if required infrastructure configuration is unavailable.

### `application.properties`

Contains only:

```properties
spring.application.name=engine-server
```

The file does not yet configure PostgreSQL. This is why a full application startup currently fails during datasource initialization before database work is added in later steps.

### `pom.xml`

Defines:

- Java 21;
- Spring Boot 4.2.0;
- actuator;
- JPA;
- Web MVC;
- PostgreSQL runtime driver;
- Spring test dependencies;
- Spring Boot Maven plugin.

JUnit 5 is available through the Spring test starters. There is no separate JUnit dependency needed for these unit tests.

## Progress files

### `docs/GUIDE.md`

The project source of truth. It defines the architecture, model, API contract, algorithms, step order, testing rules, and current build scope.

### `docs/PROGRESS.md`

Tracks the current build step and handoff state.

For Step 1.1 it records:

- implementation completed;
- 9 graph validation tests passing;
- configurable handler decision;
- Maven wrapper limitation;
- next task of committing the working change.

## Running the tests

Run the focused test class:

```bash
cd /workspaces/WorkflowEngine/engine-server
mvn -Dtest=GraphValidatorTests test
```

Run every test:

```bash
cd /workspaces/WorkflowEngine/engine-server
mvn test
```

Compile and package without tests:

```bash
cd /workspaces/WorkflowEngine/engine-server
mvn -DskipTests package
```

Test reports are written below:

```text
engine-server/target/surefire-reports/
```

The latest focused run reported:

```text
Tests run: 9, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

## Running the application

At the current scope, Spring startup requires later database configuration:

```bash
cd /workspaces/WorkflowEngine/engine-server
mvn spring-boot:run
```

The application currently does not expose graph validation over HTTP. In later steps, an API endpoint can call `GraphValidator.validate(...)` and map `InvalidWorkflowException` to HTTP 400.

## Maven wrapper limitation

The checked-out `mvnw` script cannot currently run because:

- `./mvnw` may not have executable permission;
- `.mvn/wrapper/maven-wrapper.properties` is missing.

Use system Maven (`mvn`) until the wrapper is restored or repaired. Restoring the wrapper is outside the current Step 1.1 scope.
