# Step 1.4: Handlers and Single-Process Execution

## Scope

Implement the Step 1.4 handler contract, registry, executor, scheduler, API additive fields, integration tests, manual end-to-end check, and carry-over fixes. Step 2 distributed workers, leases, retries, and heartbeats are deliberately out of scope.

Plan:
1. Establish the baseline and journal.
2. Fix the Step 1.3 carry-over issues.
3. Add enum-backed entity state and repository queries.
4. Add handler registry, log/sleep handlers, and unknown-handler validation.
5. Implement short-transaction claiming and completion plus run progression.
6. Add the opt-in scheduler and API attempt/error fields.
7. Add focused unit and PostgreSQL integration coverage.
8. Run the complete suite and fix failures.
9. Perform the manual end-to-end check.
10. Clean build output, commit all phases, and revise progress documentation.

## Work log

- Phase baseline: checked PostgreSQL 16 on `localhost:5433`, added the journal and `.gitignore`, and ran the baseline suite. The first run exposed a Jackson annotation-package mismatch; restoring `com.fasterxml.jackson` annotations and the existing Jackson 2-compatible API resolved it.
- Phase A: added `TaskStatus`, `RunStatus`, and `EventType`; mapped JPA enum columns with `STRING`; fixed null `dependsOn`, blank workflow/step/handler validation, latest-50 run listing, `saveAndFlush`, and conflict handling.
- Phase B: added `TaskContext`, `TaskHandler`, `HandlerRegistry`, `LogHandler`, `SleepHandler`, registry-aware service validation, and unit tests.
- Phase C: added `TaskExecutor`, `RunProgression`, run locking, ownership checks, success/failure completion, and integration tests.
- Phase D: added scheduling configuration and scheduler toggle/properties.
- Phase E: added `attempt` and `lastError` to task API responses and test assertions.
- Phase F: ran the full suite; 23 tests passed. The test suite initially hit an application-context error because the test `application.properties` shadowed the main datasource properties; the test datasource settings were restored.
- SQL verification: ran `WorkflowApiIntegrationTest#listsRunsAndReturnsRunDetailsOrNotFound` with `-Dlogging.level.org.hibernate.SQL=DEBUG`. The list query now fetches the run and definition together with an entity graph. Before the fix, the baseline list implementation loaded runs without a join and could lazily load definitions for each row; after the fix, the list test passed and the run/definition query was issued through the latest-50 repository query.
- Phase G: started the app on port 8080, created `order`, started run `01a5a85d-e9c6-4761-b926-0e35bb5b6b12`, and observed `SUCCEEDED`; unknown and cyclic definitions both returned HTTP 400.

## Files added

- `engine-server/src/main/java/com/engine/engine_server/handler/TaskContext.java`: task execution context record.
- `engine-server/src/main/java/com/engine/engine_server/handler/TaskHandler.java`: handler contract.
- `engine-server/src/main/java/com/engine/engine_server/handler/HandlerRegistry.java`: startup registry and duplicate-name guard.
- `engine-server/src/main/java/com/engine/engine_server/handler/LogHandler.java`: `log` handler.
- `engine-server/src/main/java/com/engine/engine_server/handler/SleepHandler.java`: configurable `sleep` handler.
- `engine-server/src/main/java/com/engine/engine_server/engine/TaskStatus.java`: persisted task states.
- `engine-server/src/main/java/com/engine/engine_server/engine/RunStatus.java`: persisted run states.
- `engine-server/src/main/java/com/engine/engine_server/engine/EventType.java`: persisted event types.
- `engine-server/src/main/java/com/engine/engine_server/engine/TaskExecutor.java`: claim, execute, success and failure logic.
- `engine-server/src/main/java/com/engine/engine_server/engine/RunProgression.java`: child promotion and run completion logic.
- `engine-server/src/main/java/com/engine/engine_server/engine/TaskExecutionScheduler.java`: fixed-delay execution loop.
- `engine-server/src/main/java/com/engine/engine_server/config/SchedulingConfig.java`: scheduling enablement.
- `engine-server/src/main/java/com/engine/engine_server/api/ConflictException.java`: HTTP 409 conflict exception.
- `engine-server/src/test/java/com/engine/engine_server/handler/HandlerRegistryAndHandlerTests.java`: handler and registry tests.
- `engine-server/src/test/java/com/engine/engine_server/engine/TaskExecutorIntegrationTest.java`: PostgreSQL executor tests.
- `engine-server/src/test/resources/application.properties`: test datasource and disabled executor.
- `.gitignore`: ignores Maven build output.

## Files updated

- `engine-server/src/main/java/com/engine/engine_server/api/WorkflowService.java`: registry validation, enums, conflict handling and latest-50 listing.
- `engine-server/src/main/java/com/engine/engine_server/api/ApiResponses.java`: additive attempt/lastError fields.
- `engine-server/src/main/java/com/engine/engine_server/api/ApiExceptionHandler.java`: 409 mapping.
- `engine-server/src/main/java/com/engine/engine_server/engine/GraphValidator.java`: blank workflow name validation.
- `engine-server/src/main/java/com/engine/engine_server/engine/WorkflowStep.java`: preserved Jackson compatibility and defensive dependencies.
- `engine-server/src/main/java/com/engine/engine_server/persistence/TaskRunEntity.java`: enum-backed task status.
- `engine-server/src/main/java/com/engine/engine_server/persistence/WorkflowRunEntity.java`: lazy definition and enum-backed run status.
- `engine-server/src/main/java/com/engine/engine_server/persistence/TaskEventEntity.java`: enum-backed event type.
- `engine-server/src/main/java/com/engine/engine_server/persistence/TaskRunRepository.java`: ready claim query.
- `engine-server/src/main/java/com/engine/engine_server/persistence/WorkflowRunRepository.java`: latest-50 entity graph and locked run lookup.
- `engine-server/src/main/resources/application.properties`: scheduler and sleep settings.
- `engine-server/src/test/java/com/engine/engine_server/api/WorkflowApiIntegrationTest.java`: enum assertions and API validation cases.
- `engine-server/src/test/java/com/engine/engine_server/engine/GraphValidatorTests.java`: blank-name/key/handler tests.
- `engine-server/src/test/java/com/engine/engine_server/persistence/PersistenceTest.java`: enum persistence coverage.
- `docs/PROGRESS.md`: Step 1.4 completion and next-step plan.

## Design decisions

- Enums preserve the database text values while adding Java type safety.
- Claims remain process-local and short: one process is safe only for Step 1.4.
- Run locking serializes simultaneous parent completions so child promotion is not lost.
- Failure is temporary fail-fast, with no retries or backoff.
- Unknown handlers are validated only against the Spring handler registry.
- The test-only `fail` handler is imported only in the executor integration test.
- The scheduler is enabled by default but disabled in test configuration.

## Behavior as implemented

| Transition | Event |
| :--- | :--- |
| Run created | `RUN_STARTED` |
| Dependency-free task created | `TASK_READY` |
| READY task claimed | `TASK_CLAIMED` |
| Claimed task succeeds | `TASK_SUCCEEDED`; children become READY and receive `TASK_READY` |
| All tasks succeed | Run becomes SUCCEEDED and receives `RUN_SUCCEEDED` |
| Claimed task fails | `TASK_FAILED`, then `TASK_DEAD` |
| Run fails | `RUN_FAILED`; PENDING and READY tasks become SKIPPED with `TASK_SKIPPED` |

## Verification

Exact command:

```text
mvn -f engine-server/pom.xml test
Tests run: 23, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

PostgreSQL SQL verification command:

```text
mvn -f engine-server/pom.xml -Dtest=WorkflowApiIntegrationTest#listsRunsAndReturnsRunDetailsOrNotFound -Dlogging.level.org.hibernate.SQL=DEBUG test
Tests run: 1, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

Manual final JSON showed `status:"SUCCEEDED"`, all tasks `SUCCEEDED`, and `finishedAt` set. Unknown handler and cycle requests returned HTTP 400.

## Problems encountered and resolutions

- The baseline suite failed to compile after I changed `WorkflowStep` to a nonexistent `tools.jackson.annotation` package. `tools.jackson.databind` exists, but the annotation package is not present; restored `com.fasterxml.jackson.annotation`.
- The first post-enum suite lost datasource configuration because `src/test/resources/application.properties` replaced the main test properties. Restored the PostgreSQL, JPA, and Flyway test settings and kept only `engine.executor.enabled=false` extra.
- The failure integration test created a `fail` handler not accepted by GraphValidator. I made `WorkflowService` construct GraphValidator with the registry names, allowing test-only handlers while keeping the no-argument validator behavior and unit tests unchanged.
- Registry validation initially let GraphValidator reject an unknown handler with the step-specific message instead of the available-handler message. I added service handling for that validation case so the registry supplies the final 400 message.

## Known limitations

- A task left RUNNING by a crash stays RUNNING; the reaper arrives in Step 3.
- `timeout_seconds` is not enforced.
- There are no retries yet.
- There are no leases yet.
- One process executes tasks; SKIP LOCKED, leases and heartbeats are deferred.

## Scope confirmation

No migration or extra REST endpoint was added. No new Maven dependency was added. The only schema/API additive change is the requested `attempt` and `lastError` task fields.
