# Step 2.2: Atomic SKIP LOCKED Claim

## Scope

Replace the process-local READY task claim with one PostgreSQL `FOR UPDATE SKIP LOCKED` statement and add lease fields to the worker claim. It deliberately does not add heartbeats, owner-checked completion, retries, lease reaping, timeout enforcement, or a migration.

## Work log

- Phase E: added `TaskClaimRepository` using `NamedParameterJdbcTemplate`.
- Phase F: wired claims and task-claimed events into `TransactionTemplate`, and added explicit worker-id overloads for tests.
- Cleared `lease_until` on both success and failure completion while retaining `lease_owner`.
- Added lease, ordering, rollback, 200-task concurrency, and diamond concurrency integration coverage.
- Ran the claim integration suite and repeated the 200-task concurrency test five times.
- Packaged and ran an API-only process, then three workers, against real PostgreSQL.

## Files added

- `engine-server/src/main/java/com/engine/engine_server/persistence/TaskClaimRepository.java`: atomic claim repository and returned task record.
- `engine-server/src/test/java/com/engine/engine_server/engine/TaskClaimIntegrationTest.java`: claim and concurrency integration tests.
- `scripts/run-api.sh`: packaged API-role launcher.
- `scripts/run-worker.sh`: packaged worker-role launcher.
- `docs/STEP_2_2.md`: this implementation journal.

## Files updated

- `engine-server/src/main/java/com/engine/engine_server/engine/TaskExecutor.java`: atomic claim, same-transaction event, worker identity, lease property, and completion lease clearing.
- `engine-server/src/main/resources/application.properties`: `engine.worker.lease-seconds=30`.
- `engine-server/src/test/java/com/engine/engine_server/engine/TaskExecutorIntegrationTest.java`: updated stale claim record type.
- `README.md`: API and worker role commands.
- `docs/PROGRESS.md`: Step 2.1 and 2.2 completion.

## Design decisions

- `NamedParameterJdbcTemplate` was preferred because the claim is an update-returning statement and one short transaction; a Spring Data `@Modifying` native query would return a count rather than the returned task record.
- PostgreSQL `now()` supplies ordering and lease timing, avoiding JVM/database clock skew.
- Claim update and `TASK_CLAIMED` event commit in the same `TransactionTemplate`.
- Handler execution remains outside any transaction.
- Lease length is configurable with `engine.worker.lease-seconds=30`.
- `lease_until` is cleared on success and failure; `lease_owner` remains as a record of execution ownership.
- Step 2.3 owner-and-attempt completion checks remain out of scope.

## Verification

Full suite:

```text
Tests run: 33, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

The 200-task concurrency test passed five times:

```text
repeat 1: Tests run: 1, Failures: 0, Errors: 0, Skipped: 0, BUILD SUCCESS
repeat 2: Tests run: 1, Failures: 0, Errors: 0, Skipped: 0, BUILD SUCCESS
repeat 3: Tests run: 1, Failures: 0, Errors: 0, Skipped: 0, BUILD SUCCESS
repeat 4: Tests run: 1, Failures: 0, Errors: 0, Skipped: 0, BUILD SUCCESS
repeat 5: Tests run: 1, Failures: 0, Errors: 0, Skipped: 0, BUILD SUCCESS
```

Manual distributed run:

- API alone: order run remained `RUNNING` after 5 seconds with no task `SUCCEEDED`.
- Three workers: order run reached `SUCCEEDED`; `stock`, `payment`, and `email` all reached `SUCCEEDED`, with `email` after both parents.
- One 100-task `sleep` run reached `SUCCEEDED` with 100/100 tasks succeeded.
- Worker spread: `35`, `33`, and `32` tasks.
- Duplicate-claim query returned zero rows.
- SIGTERM stopped all three workers and the API cleanly; no role process remained.

## Problems encountered and resolutions

- Role context test discovery initially found only the outer identity test. Separate top-level API, worker, and default context test classes restored the four expected role tests.
- No concurrency failure occurred. No claim SQL or locking change was required.
- No database or migration issue occurred.

## Known limitations

- No heartbeats; a task longer than the lease has an expired lease.
- No expired-lease reclaim; a crashed RUNNING task stays RUNNING.
- Completion does not yet check `lease_owner`.
- `timeout_seconds` is not enforced.
- No retries or backoff are implemented.

## Scope confirmation

No migration, endpoint, Maven dependency, or response-shape change was added.
