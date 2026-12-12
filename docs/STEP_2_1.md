# Step 2.1: API and Worker Roles

## Scope

Split the existing application into `api` and `worker` Spring profiles while retaining default combined mode. This step adds worker identity and startup/shutdown configuration. It deliberately does not add heartbeats, owner-checked completion, retries, or a lease reaper.

## Work log

- Baseline: PostgreSQL `localhost:5433` was reachable, the baseline Maven suite passed 23 tests, and `idx_task_ready`/`idx_task_lease` were present in `V1__init.sql`.
- Verified `spring-boot-jdbc` and `spring-jdbc` are transitively available from `spring-boot-starter-data-jpa`; no JDBC dependency was added.
- Verified `spring-boot-maven-plugin` produced executable JAR `engine-server/target/engine-server-0.0.1-SNAPSHOT.jar`.
- Added negated profiles to API and worker beans and scheduling configuration.
- Added `WorkerIdentity`, role startup logging, role-specific properties, and graceful shutdown properties.
- Added default, API, worker, and identity tests.

## Files added

- `engine-server/src/main/java/com/engine/engine_server/worker/WorkerIdentity.java`: per-process worker id.
- `engine-server/src/main/java/com/engine/engine_server/config/RoleStartupLogger.java`: API and worker startup log lines.
- `engine-server/src/main/resources/application-api.properties`: API-only placeholder settings.
- `engine-server/src/main/resources/application-worker.properties`: headless worker setting.
- `engine-server/src/test/java/com/engine/engine_server/RoleWiringTest.java`: worker identity unit test.
- `engine-server/src/test/java/com/engine/engine_server/role/DefaultRoleWiringTest.java`: default role context.
- `engine-server/src/test/java/com/engine/engine_server/role/ApiRoleWiringTest.java`: API-only context.
- `engine-server/src/test/java/com/engine/engine_server/role/WorkerRoleWiringTest.java`: worker-only context.
- `docs/STEP_2_1.md`: this implementation journal.

## Files updated

- `engine-server/src/main/java/com/engine/engine_server/api/WorkflowApiController.java`: added `@Profile("!worker")`.
- `engine-server/src/main/java/com/engine/engine_server/api/ApiExceptionHandler.java`: added `@Profile("!worker")`.
- `engine-server/src/main/java/com/engine/engine_server/api/WorkflowService.java`: added `@Profile("!worker")`.
- `engine-server/src/main/java/com/engine/engine_server/worker/TaskExecutor.java`: added `@Profile("!api")`.
- `engine-server/src/main/java/com/engine/engine_server/worker/TaskExecutionScheduler.java`: added `@Profile("!api")`.
- `engine-server/src/main/java/com/engine/engine_server/worker/SchedulingConfig.java`: limited scheduling to `!api`.
- `engine-server/src/main/resources/application.properties`: lease, shutdown, and lifecycle settings.
- `docs/PROGRESS.md`: Step 2 role progress.

## Design decisions

- Negated profiles keep default mode combined while API and worker processes start alone.
- `HandlerRegistry` remains shared because API validation and worker execution both need it.
- `WorkflowService` remains API-only and receives no worker dependency.
- `TaskClaimRepository`, `TaskExecutor`, and `TaskExecutionScheduler` remain worker-side; shared persistence and run progression remain unprofiled.
- Worker ids use hostname, process pid, and six random lowercase hex characters once per JVM.
- Flyway is left enabled for both profiles.
- Graceful shutdown uses Spring lifecycle and scheduling wait settings.

## Verification

Exact baseline command:

```text
mvn -f engine-server/pom.xml test
Tests run: 23, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

The Spring role suite and full suite pass after the split:

```text
Tests run: 33, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

Package verification produced the executable JAR above.

## Problems encountered and resolutions

- The first role wiring test used nested static context classes and Maven discovered only the outer identity test. Refactored the role contexts into separate top-level test classes and reran the suite.
- No database or migration problem was encountered; PostgreSQL was reachable and Flyway migration validation passed.

## Known limitations

- No heartbeats or expired-lease reaper are present.
- Task result writes do not yet check lease owner.
- `timeout_seconds` is not enforced.
- No retries or backoff are present.

## Scope confirmation

No migration, endpoint, Maven dependency, or response-shape change was added for the role split.
