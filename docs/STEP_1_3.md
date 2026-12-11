# Step 1.3: Workflow and Run REST APIs

## Scope

Implemented Step 1.3 only: workflow definition creation, initial run creation, run listing, and run details. Existing schema, entities, graph validation rules, and datasource configuration were retained.

No task handlers, scheduled execution loop, leases, heartbeats, retries, or events endpoint were added.

## Files added

- `engine-server/src/main/java/com/engine/engine_server/api/ApiResponses.java`
- `engine-server/src/main/java/com/engine/engine_server/api/ApiExceptionHandler.java`
- `engine-server/src/main/java/com/engine/engine_server/api/ResourceNotFoundException.java`
- `engine-server/src/main/java/com/engine/engine_server/api/WorkflowApiController.java`
- `engine-server/src/main/java/com/engine/engine_server/api/WorkflowService.java`
- `engine-server/src/test/java/com/engine/engine_server/api/WorkflowApiIntegrationTest.java`

## Files updated

- `engine-server/src/main/java/com/engine/engine_server/persistence/WorkflowDefinitionRepository.java`
- `engine-server/src/main/java/com/engine/engine_server/persistence/WorkflowRunRepository.java`
- `engine-server/src/main/java/com/engine/engine_server/persistence/TaskRunRepository.java`
- `engine-server/src/main/java/com/engine/engine_server/persistence/TaskDependencyRepository.java`
- `engine-server/src/main/java/com/engine/engine_server/persistence/TaskEventRepository.java`
- `docs/PROGRESS.md`

## API behavior

| Method and path | Behavior |
| :--- | :--- |
| `POST /workflows` | Validates the submitted definition with `GraphValidator`; saves its JSON spec with version `1` for a new name or `max(version) + 1`; returns `201` with `{ "id": "<definition UUID>" }`. `InvalidWorkflowException` returns `400`. |
| `POST /workflows/{id}/runs` | Returns `404` for an unknown definition. In one `@Transactional` service method, creates a `RUNNING` run, creates tasks, saves dependencies and writes initial events; returns `201` with `{ "id": "<run UUID>" }`. |
| `GET /runs` | Returns run records with `id`, `definitionId`, `status`, `createdAt`, and `finishedAt`. |
| `GET /runs/{id}` | Returns the run fields, task IDs/keys/handlers/states, and each task's dependency keys. Returns `404` when the run does not exist. |

During run initialization, tasks with no dependencies are `READY` and receive `next_run_at` set to the current time; dependent tasks are `PENDING`. The service inserts one `RUN_STARTED` event and one `TASK_READY` event for each initially ready task.

## Verification

Ran the full suite with system Maven against the configured PostgreSQL 16 database:

```text
mvn -f engine-server/pom.xml test
Tests run: 14, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

The three new integration tests verify valid and cyclic definition responses, version increments, run initialization and persisted dependencies/events, run list/detail payloads, and unknown-resource `404` responses. `git diff --check` also passed.

## Problems encountered and resolutions

### Maven location and wrapper

The initial system Maven command ran at the repository root and failed because that directory has no `pom.xml`; the Maven project is under `engine-server/`. All subsequent build and test commands used `mvn -f engine-server/pom.xml ...`. The repository progress notes that the Maven wrapper properties file is missing, so system `mvn` was used as requested rather than invoking the wrapper.

### Jackson API version mismatch

The first compile failed because the new API service and integration test imported Jackson 2 databind classes (`com.fasterxml.jackson.databind.ObjectMapper` and `com.fasterxml.jackson.core.type.TypeReference`), which are not on this Spring Boot 4 project's classpath. The existing model's Jackson annotations did not imply that Jackson 2 databind was available. I inspected the resolved Maven dependencies; they provide Jackson 3 (`tools.jackson.databind` and `tools.jackson.core`). I updated the new service and test to use those provided classes. The next compile of both main and test sources succeeded. Maven also logged 401 warnings while checking metadata from optional/private plugin repositories; they did not prevent dependencies from resolving or builds from succeeding.

### PostgreSQL availability and access

Initially the configured endpoint, `localhost:5433/flowengine`, had no listener. Inspection showed a local PostgreSQL 16 cluster stopped on port 5432. The cluster was started, but administrative inspection via `sudo -A -u postgres psql` could not proceed after the secure sudo prompt was cancelled; I did not retry that prompt. The default `postgres` password also did not authenticate over TCP on port 5432, and local peer access failed because there is no `codespace` database role. I asked how to proceed instead of changing datasource settings or attempting further privileged access. After the configured endpoint became available, `pg_isready -h localhost -p 5433` succeeded and Maven logs confirmed tests connected to PostgreSQL 16.16 at the existing configured URL. No datasource configuration was changed.

### Dependency ordering assumption in the first test run

The initial integration run passed persistence, context, and graph-validation tests, but one API assertion failed because it expected dependency keys in the workflow JSON order (`stock`, then `payment`) while the repository query returned the persisted relationship keys alphabetically (`payment`, then `stock`). The schema has no dependency-order column and the API contract doesn't promise array ordering. I changed the test to assert both expected dependencies without imposing an order. I also made the run-list test locate its run by ID rather than assume it is the first database row, and strengthened the event check to verify `TASK_READY` events refer exactly to ready task IDs. The subsequent full PostgreSQL-backed suite passed.

### Build-output cleanup

Maven created an untracked `engine-server/target/` directory because the workspace does not ignore it. After verification, I removed only that generated project output with `mvn -f engine-server/pom.xml clean`; the final `git diff --check` passed and the generated directory no longer appears in the worktree status.

## Scope confirmation

Step 1.3 is complete. No handler execution, scheduling, lease/heartbeat, retry, or schema changes were made. Step 1.4 is next.
