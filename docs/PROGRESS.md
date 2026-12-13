# Progress

Current step: Step 2 complete (2.1, 2.2, 2.3). Next is Step 3.
Last working commit: `8f467e3` (Step 2.3 implementation is complete in the worktree and awaiting the user's local commit)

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
- Worker package refactor (`8f467e3`) retained role separation and shared packages.
- Implemented Step 2.3 heartbeats and owner-and-attempt guarded completion.
- Ran the complete Maven suite: 45 tests, 0 failures, 0 errors.
- Repeated the 200-task concurrency test five times with 0 failures each.

## In progress (file and what is left)

- None. Step 1.4 is complete.

## Known bugs

- The repository Maven wrapper is incomplete because `.mvn/wrapper/maven-wrapper.properties` is absent; system Maven was used successfully for verification.
- `docs/GUIDE.md` is absent; the guide source of truth currently remains at repository root `GUIDE.md`.
- A task left RUNNING by a crash stays RUNNING until the Step 3 reaper.
- `timeout_seconds` stops renewal and interrupts the handler, but does not mark the task failed or retry it.
- There are no retries or backoff.
- `PackageRulesTest` is absent locally.
- `docs/REFACTOR_WORKER_PACKAGE.md` is absent locally.
- The "Package layout" block is absent from `GUIDE.md`; the guide is at repository root `GUIDE.md`, not `docs/GUIDE.md`.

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
- Carry `(taskId, leaseOwner, attempt)` in `ClaimedTask`; renewal is a one-row database-clock autocommitted SQL update.
- Use one daemon `task-heartbeat` thread and catch `Throwable` in ticks so exceptions cannot silently cancel heartbeat scheduling.
- Lock a heartbeat handle for stop-versus-lost/interrupt transitions, preventing a late interrupt after `stop()` returns.
- Discard a lost task's result and write no state or event; stale completions are rejected before mutation.
- Guard completion by locking the run row, then the task row with status RUNNING plus matching owner and attempt.

## Next task

- Step 3 in the guide's order: add the reaper every 5 seconds, use run-row-first then task-row locking, recheck the lease, retry or mark DEAD, add backoff `min(5 × 2^(attempt − 1), 300)` plus 0–2 seconds, enforce `max_attempts`, handle timeout, DEAD and SKIPPED states and manual retry, add the `flaky` and `mock_payment` handlers, and add `GET /runs/{id}/events`. Step 3 touches `TaskClaimRepository`, `TaskExecutor`, `TaskRunRepository`, `WorkflowRunRepository`, and `RunProgression`.

Milestones:
- [x] Step 0: project runs and connects to the database
- [x] Step 1: single-process engine passes its check
- [x] Step 2.1: API and worker roles
- [x] Step 2.2: atomic SKIP LOCKED claim and leases
- [x] Step 2.3: heartbeats and owner-and-attempt guarded completion
- [x] Step 2: three workers pass the 100-task test
- Step 3: all failure cases pass
- Step 4: deployed with demo and README
