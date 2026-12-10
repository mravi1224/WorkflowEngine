# Progress

Current step: 1.2
Last working commit:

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

## In progress (file and what is left)

- Step 1.2 implementation and verification are complete; ready for review and commit.

## Known bugs

- The repository Maven wrapper is incomplete because `.mvn/wrapper/maven-wrapper.properties` is absent; system Maven was used successfully for verification.
- `docs/GUIDE.md` is absent; the guide source of truth currently remains at repository root `GUIDE.md`.

## Decisions made and why

- Keep Step 1.1 isolated to workflow definition models, graph validation, and unit tests.
- Use a configurable handler-name set with the four guide handlers as the default.
- Keep Step 1.2 limited to Flyway, JPA entities, Spring Data repositories, configuration, and persistence verification.
- Use `Instant` for `timestamptz` columns and `@JdbcTypeCode(SqlTypes.JSON)` for `jsonb` columns.

## Next task

- Commit the working migration and persistence layer, then begin Step 1.3 REST APIs.

Milestones:
- Step 0: project runs and connects to the database
- Step 1: single-process engine passes its check
- Step 2: three workers pass the 100-task test
- Step 3: all failure cases pass
- Step 4: deployed with demo and README
