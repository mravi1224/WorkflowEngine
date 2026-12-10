# Step 1.2: Flyway Migration and Persistence Layer

## Scope

Step 1.2 added only the database migration, JPA entities, Spring Data JPA repositories, and persistence configuration for the workflow engine. It did not add REST controllers, task handlers, scheduled workers, or claim/completion algorithms.

The implementation is based on the schema and build plan in the repository root `GUIDE.md`.

## Files Added or Updated

### Migration

- `engine-server/src/main/resources/db/migration/V1__init.sql`

The migration creates all six tables required by the guide:

1. `workflow_definition`
2. `workflow_run`
3. `task_run`
4. `task_dependency`
5. `task_event`
6. `side_effect`

It also creates both partial indexes:

- `idx_task_ready` on `task_run(next_run_at)` where `status = 'READY'`
- `idx_task_lease` on `task_run(lease_until)` where `status = 'RUNNING'`

The migration uses the guide's exact table names, column names, PostgreSQL types, primary keys, foreign keys, defaults, unique constraints, and index predicates.

### JPA Entities

The following entities were added in `com.engine.engine_server.persistence`:

- `WorkflowDefinitionEntity`
- `WorkflowRunEntity`
- `TaskRunEntity`
- `TaskDependencyEntity`
- `TaskDependencyId`
- `TaskEventEntity`
- `SideEffectEntity`

The entities follow these mappings:

- UUID identifiers use `UUID` and PostgreSQL `uuid`.
- `timestamptz` columns use `Instant`.
- `jsonb` columns use `@JdbcTypeCode(SqlTypes.JSON)`.
- `task_event.id` maps to PostgreSQL `bigserial`.
- `task_dependency` uses `TaskDependencyId`, an embedded composite primary key containing `runId`, `stepKey`, and `dependsOn`.
- Default values and generated identifiers are initialized with JPA `@PrePersist` callbacks where the entities need them.

No API or engine classes were changed as part of this step.

### Spring Data Repositories

The following repository interfaces extend `JpaRepository`:

- `WorkflowDefinitionRepository`
- `WorkflowRunRepository`
- `TaskRunRepository`
- `TaskDependencyRepository`
- `TaskEventRepository`
- `SideEffectRepository`

Spring scanned six repository interfaces successfully.

### Maven Dependencies

The Spring Boot 4 project required all of the following Flyway-related dependencies:

- `spring-boot-starter-flyway`
- `flyway-core`
- `flyway-database-postgresql`

The PostgreSQL JDBC dependency was already present and remains runtime-scoped.

### Configuration

`engine-server/src/main/resources/application.properties` now preserves the existing datasource URL:

```properties
spring.datasource.url=${SPRING_DATASOURCE_URL:jdbc:postgresql://localhost:5433/flowengine}
spring.datasource.username=${SPRING_DATASOURCE_USERNAME:postgres}
spring.datasource.password=${SPRING_DATASOURCE_PASSWORD:postgres}
spring.jpa.hibernate.ddl-auto=validate
spring.flyway.enabled=true
```

Hibernate is therefore in validation mode: it does not create or alter tables and verifies that the entity mappings match the migrated PostgreSQL schema.

## Persistence Test

`engine-server/src/test/java/com/engine/engine_server/persistence/PersistenceTest.java` is a transactional Spring Boot integration test against the real PostgreSQL database.

It:

1. Creates and saves a workflow definition.
2. Creates and saves a workflow run.
3. Creates and saves a task run.
4. Creates and saves a task dependency.
5. Creates and saves a task event.
6. Creates and saves a side-effect record.
7. Reads each entity back by its repository and verifies that it exists.

The test uses PostgreSQL JSONB mappings and is rolled back after execution so it does not leave test data in the database.

## Problems Encountered

### 1. Flyway Was Not Running

The first test run used Hibernate validation before Flyway had initialized the database. Hibernate correctly reported that tables such as `side_effect` were missing.

The database was empty because the project initially had Flyway disabled and only the PostgreSQL JDBC driver configured. Hibernate could not create the schema because `ddl-auto=validate` was the intended final setting.

Resolution:

- Enabled Flyway in `application.properties`.
- Added the Flyway dependencies required by Spring Boot 4.
- Added the migration under the standard `db/migration` resource path.

### 2. Spring Boot 4 Flyway Dependency Layout

The initial Flyway dependency setup was incomplete for this Spring Boot version. The PostgreSQL Flyway support alone did not register the complete Flyway startup integration.

Resolution:

- Added `spring-boot-starter-flyway`.
- Retained `flyway-core`.
- Added `flyway-database-postgresql`.

After this, Flyway initialized during application context startup and reported that migration v1 was successfully applied.

### 3. Missing `docs/GUIDE.md`

The user requested that `docs/GUIDE.md` be read, but the repository did not contain that file. The guide source was the root `GUIDE.md`, which was read completely. No change was made to the guide location.

This file is still noted in `docs/PROGRESS.md` as a known repository inconsistency.

### 4. Maven Wrapper Incomplete

The repository's Maven wrapper is incomplete because `.mvn/wrapper/maven-wrapper.properties` is absent.

Resolution:

- Used the system Maven installation for all verification commands.
- This did not affect the application or persistence implementation.

## Verification

The implementation was verified in stages:

### Full Test Suite

The complete Maven suite passed:

```text
Tests run: 11
Failures: 0
Errors: 0
```

This includes:

- 9 graph-validation tests
- 1 application-context test
- 1 persistence integration test

### Flyway Migration

Flyway applied migration v1 successfully to the `flowengine` PostgreSQL database.

```text
Successfully applied 1 migration to schema "public", now at version v1
```

The `flyway_schema_history` table recorded migration `1 - init` as successful.

### Schema Validation

Application startup completed with Hibernate schema validation enabled. Hibernate found and validated the migrated tables and entity mappings.

### Table Verification

PostgreSQL contained the six guide tables plus Flyway's history table:

- `workflow_definition`
- `workflow_run`
- `task_run`
- `task_dependency`
- `task_event`
- `side_effect`
- `flyway_schema_history`

### Partial Index Verification

Both guide indexes existed:

- `idx_task_ready`
- `idx_task_lease`

### Application Startup

The Spring Boot application was started successfully against PostgreSQL on port `5433`.

The Actuator health endpoint returned:

```json
{"groups":["liveness","readiness"],"status":"UP"}
```

The temporary application process was stopped after verification.

## Scope Confirmation

Step 1.2 did not implement:

- REST API controllers
- Workflow or run endpoints
- Task handlers
- `@Scheduled` worker loops
- Claim or lease logic
- Heartbeats
- Reaper or retry logic
- Event-writing algorithms
- REST test coverage

Those items belong to later steps in the guide.

## Final Status

Step 1.2 is complete and ready for review or commit. The migration and persistence layer were verified against PostgreSQL, and the focused repository test passes.
