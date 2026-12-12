# Progress

Current step: Steps 2.1 and 2.2 complete. Next is Step 2.3.
Last working commit: 1a37ad7

## Done

- Read the project guide and confirmed scope for graph validation.
- Created the Step 1.1 progress log.
- Added `WorkflowDefinition`, `WorkflowStep`, `InvalidWorkflowException`, and `GraphValidator` in the `engine` package.
- Added JUnit 5 coverage for linear chains, diamond DAGs, missing/empty steps, self-cycles, multi-node cycles, duplicate keys, unknown dependencies, unknown handlers, and configurable handlers.
- Added detailed implementation and test documentation in `docs/ENGINE_VALIDATION.md`.
- Ran `GraphValidatorTests`: 9 tests, 0 failures, 0 errors.
- Added `V1__init.sql` with all six guide tables and both partial task indexes.
- Added JPA entities and Spring Data repositories in the `persistence` package.
- Added Flyway support and configured Hibernate schema validation.
- Added a PostgreSQL persistence test covering save/read operations for all six entities.
- Ran the complete Maven suite: 11 tests, 0 failures, 0 errors.
- Verified Flyway migration v1, Hibernate validation, the `/actuator/health` endpoint, and the two partial indexes.
- Implemented the Step 1.3 workflow and run REST APIs in the `api` package.
- Added workflow definition validation, per-name version increments, transactional run/task/dependency/event initialization, run listing, and run details.
- Added PostgreSQL-backed API integration tests for valid/cyclic workflow creation, versioning, initial run state and events, run payloads, and not-found responses.
- Ran the complete Maven suite against PostgreSQL: 14 tests, 0 failures, 0 errors.
- Documented Step 1.3 in `docs/STEP_1_3.md`.
- Implemented Step 1.4 handlers, single-process execution, scheduling, enum-backed states, and additive task response fields.
- Ran the complete Maven suite: 23 tests, 0 failures, 0 errors.
- Split API and worker roles with negated Spring profiles and retained combined default mode.
- Added worker identity and startup role logging.
- Added `TaskClaimRepository` with PostgreSQL `FOR UPDATE SKIP LOCKED`.
- Ran the complete Maven suite: 33 tests, 0 failures, 0 errors.
- Repeated the 200-task concurrency test five times with 0 failures each.
- Ran API plus three workers against the 100-task run successfully.

## In progress (file and what is left)

- None. Step 1.4 is complete.

## Known bugs

- The repository Maven wrapper is incomplete because `.mvn/wrapper/maven-wrapper.properties` is absent; system Maven was used successfully for verification.
- `docs/GUIDE.md` is absent; the guide source of truth currently remains at repository root `GUIDE.md`.
- A task left RUNNING by a crash stays RUNNING until the Step 3 reaper.
- `timeout_seconds` is not enforced.
- There are no retries or backoff.
- There are no leases or heartbeats.
- There are no heartbeats or lease reapers.
- Completion does not check lease owner.

## Decisions made and why

- Keep Step 1.1 isolated to workflow definition models, graph validation, and unit tests.
- Use a configurable handler-name set with the four guide handlers as the default.
- Keep Step 1.2 limited to Flyway, JPA entities, Spring Data repositories, configuration, and persistence verification.
- Use `Instant` for `timestamptz` columns and `@JdbcTypeCode(SqlTypes.JSON)` for `jsonb` columns.
- Keep Step 1.3 confined to API creation and initial run-state persistence; do not add handlers or execution scheduling before Step 1.4.
- Use the Jackson 3 `tools.jackson` API supplied by the configured Spring Boot version when converting workflow definitions to and from the persisted JSON spec.
- Use string-backed enums for task, run and event states to preserve stored text values while adding Java type safety.
- Reject empty step lists and blank workflow names, step keys or handlers.
- Validate submitted handlers against `HandlerRegistry` after graph validation.
- Keep the claim process-local and use pessimistic run locking because exactly one process is supported in Step 1.4.
- Use temporary fail-fast failure handling because retries are deferred to Step 3.
- Add `attempt` and `lastError` to task run detail responses as requested additive API fields.
- Disable the scheduler in test configuration and enable it by default for application execution.
- Use negated `api` and `worker` profiles so default mode retains both roles.
- Keep `HandlerRegistry`, repositories, entities, and `RunProgression` shared.
- Use a per-process `hostname-pid-randomhex` worker identity.
- Use PostgreSQL `now()` and a named-parameter update-returning JDBC claim under `TransactionTemplate`.
- Keep the handler outside all transactions and commit the claim plus `TASK_CLAIMED` event atomically.
- Clear `lease_until` on success and failure; keep `lease_owner` as execution history.

## Next task

- Step 2.3: add heartbeats that renew `lease_until` every 10 seconds while a handler runs, using the guide guarded update; stop stale results in `TaskExecutor.executeNextTask` and update both completion paths only with status RUNNING plus matching owner and attempt. The exact touch points are `TaskClaimRepository`, `TaskExecutor`, `TaskExecutor`'s success/failure methods, and `TaskRunEntity`/`TaskRunRepository`. Add a stale-worker completion test.

Milestones:
- [x] Step 0: project runs and connects to the database
- [x] Step 1: single-process engine passes its check
- [x] Step 2.1: API and worker roles
- [x] Step 2.2: atomic SKIP LOCKED claim and leases
- Step 3: all failure cases pass
- Step 4: deployed with demo and README
