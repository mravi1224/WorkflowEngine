# Step 2.3: Heartbeats and Owner-Guarded Completion

## Scope

Step 2.3 adds lease renewal while handlers execute and owner-and-attempt fenced completion for success and failure. It deliberately does not add reaping, retries, backoff, timeout failure, the events endpoint, or the `flaky` and `mock_payment` handlers.

## Work log

- Phase A: ran the baseline suite and confirmed the PostgreSQL test database at `localhost:5433` is reachable.
- Baseline result: 33 tests, 0 failures, 0 errors.
- Confirmed the local housekeeping findings: `PackageRulesTest`, `docs/REFACTOR_WORKER_PACKAGE.md`, and the "Package layout" block in `GUIDE.md` are absent.
- Phase B: added `leaseOwner` to `ClaimedTask` and claim `RETURNING`, database-clock `renewLease`, the heartbeat service/handle, property defaults, and constructor validation tests.
- Phase B compile encountered `org.slf44j.Logger` from a package typo and a final-class inheritance attempt in `HeartbeatService`; both were corrected.
- Phase B verification: `mvn -f engine-server/pom.xml test` passed 34 tests with 0 failures and 0 errors.
- Phase C: added the locked owner/attempt task lookup, owner-fenced success/failure, run-first/task-second lock order, boolean completion results, and executor heartbeat wiring.
- Phase C verification: `mvn -f engine-server/pom.xml test` passed 34 tests with 0 failures and 0 errors.
- Phase D: added `HeartbeatIntegrationTest` and `GuardedCompletionIntegrationTest`, fixed test isolation for timeout and promoted-task setup, and ran the complete suite.
- Phase D exact full-suite result: `mvn -f engine-server/pom.xml test` ran 45 tests with 0 failures and 0 errors.
- Five repeated 200-task concurrency runs: repeat 1 BUILD SUCCESS; repeat 2 BUILD SUCCESS; repeat 3 BUILD SUCCESS; repeat 4 BUILD SUCCESS; repeat 5 BUILD SUCCESS.
- Phase E package: `mvn -f engine-server/pom.xml -q -DskipTests package` succeeded.
- API and three workers started on port 8080 with lease 6 seconds, heartbeat 2 seconds, and sleep 20 seconds.
- Manual lease renewal: worker `codespaces-17c6fc-18594-ada1ff` renewed the lease and the run reached SUCCEEDED with `lease_until` null.
- Manual crash: owner PID 22821 was killed after 5 seconds; the task remained RUNNING with an expired lease.
- Manual graceful stop: PID 23840 received SIGTERM after 5 seconds; the task reached SUCCEEDED and the process exited cleanly.
- Manual default regression: a 100-task sleep run reached SUCCEEDED with 100 SUCCEEDED tasks, spread 33/34/33 across PIDs 25160/25203/25204; duplicate `TASK_CLAIMED` event count was 0.
- Manual shutdown: API PID 18592 and workers 25160/25203/25204 received SIGTERM and exited; no engine Java process remained.
- Final cleanup: `mvn -f engine-server/pom.xml clean` succeeded and deleted `engine-server/target`.

## Files added

- `engine-server/src/main/java/com/engine/engine_server/worker/HeartbeatService.java`: daemon scheduled heartbeat service.
- `engine-server/src/main/java/com/engine/engine_server/worker/TaskHeartbeat.java`: heartbeat handle and lock-safe lost-state tracking.
- `engine-server/src/test/java/com/engine/engine_server/worker/HeartbeatServiceConfigTest.java`: constructor and configuration validation unit tests.
- `engine-server/src/test/java/com/engine/engine_server/worker/HeartbeatIntegrationTest.java`: renewal, loss, timeout, and no-leak integration coverage.
- `engine-server/src/test/java/com/engine/engine_server/worker/GuardedCompletionIntegrationTest.java`: owner/attempt guarded completion integration coverage.
- `docs/STEP_2_3.md`: this implementation journal.

## Files updated

- `engine-server/src/main/java/com/engine/engine_server/worker/TaskClaimRepository.java`: carry `leaseOwner` in the claim token and add `renewLease`.
- `engine-server/src/main/java/com/engine/engine_server/persistence/TaskRunRepository.java`: add owner-and-attempt locked task lookup.
- `engine-server/src/main/java/com/engine/engine_server/worker/TaskExecutor.java`: run handlers with heartbeats, discard lost results, and guard completion.
- `engine-server/src/main/java/com/engine/engine_server/persistence/TaskRunEntity.java`: use only as the existing lease and attempt model.
- `engine-server/src/main/resources/application.properties`: add `engine.worker.heartbeat-seconds=10`.
- `engine-server/src/test/java/com/engine/engine_server/engine/TaskExecutorIntegrationTest.java`: update hand-built claim tokens.
- `engine-server/src/test/java/com/engine/engine_server/worker/TaskClaimIntegrationTest.java`: preserve existing claim and concurrency coverage.
- `docs/PROGRESS.md`: revise current step, bugs, decisions, milestones, and next task.

## Design decisions

- The ownership token is `(taskId, leaseOwner, attempt)`: `leaseOwner` identifies the claimant and `attempt` is the monotonic fencing token.
- Renewal is one named-parameter SQL update outside Spring transactions, using the database clock and exact owner, attempt, status, and timeout predicates.
- A false renewal means the row did not accept the renewal because it is no longer the same running owner or the timeout expired. A SQL exception is an unreachable heartbeat, not a task loss.
- Heartbeats use one daemon `ScheduledThreadPoolExecutor` thread named `task-heartbeat` and catch `Throwable` in every tick.
- The heartbeat handle uses one lock for `stopped`, lost state, and interruption; `stop()` returns only after preventing a later heartbeat interrupt.
- Lost handlers are interrupted and their result and failure are discarded because no completion event or state write is allowed.
- Completion locks the workflow run first, then fetches the task with owner/attempt/status predicates.
- The locked task lookup rejects stale completion without falling back to a blind JPA update.
- SIGTERM shutdown ordering is kept by stopping heartbeat handles only after their handler calls finish.

## Behavior as implemented

| Situation | Result |
|---|---|
| Normal success | Heartbeat stops, run-first/task-second lookup accepts the token, task succeeds and lease is cleared. |
| Handler failure | A valid token marks the task DEAD and fail-fast marks the run FAILED while skipping PENDING/READY tasks. |
| Lost lease or takeover | Heartbeat interrupts the handler and the executor discards the result with no state or event writes. |
| Timeout | Renewal is rejected after `started_at + timeout_seconds`; heartbeat interrupts the handler, but timeout does not mark failure. |
| Database error during heartbeat | Tick logs and retries; after a full lease length with no success, the handle becomes UNREACHABLE and interrupts. |

## Verification

Exact command and result lines:

```text
mvn -f engine-server/pom.xml test
Tests run: 45, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS

Five repeated 200-task runs:
repeat 1: BUILD SUCCESS
repeat 2: BUILD SUCCESS
repeat 3: BUILD SUCCESS
repeat 4: BUILD SUCCESS
repeat 5: BUILD SUCCESS
```

## Problems encountered and resolutions

- **Symptom:** Phase B compile failed with `org.slf44j.Logger` and final-class inheritance.
  - **Investigated:** the two compiler errors pointed directly at the imports and `TrackedHeartbeat` declaration.
  - **Root cause:** a logger package typo and unnecessary heartbeat subclassing.
  - **Fix:** corrected the import and removed the subclass, using a stop callback on `TaskHeartbeat`.
  - **Verified:** the Phase B suite passed 34 tests.
- **Symptom:** Phase D timeout test renewed despite the test's expired `started_at`.
  - **Investigated:** the claim statement resets `started_at` after the test SQL ran.
  - **Root cause:** test setup set timeout state before claim.
  - **Fix:** set the expired timeout state again after claim.
  - **Verified:** targeted heartbeat tests passed.
- **Symptom:** valid-failure test accidentally claimed the promoted success-run child.
  - **Investigated:** the success test left child `b` READY before the failure run was claimed.
  - **Root cause:** claim ordering selected the next READY task rather than a task in the intended run.
  - **Fix:** complete the promoted child first, then claim the failure run.
  - **Verified:** targeted guarded-completion tests passed 11/11.
- **Symptom:** repeated Maven concurrency loop exceeded the first 120-second wait.
  - **Investigated:** read the existing background shell when it continued.
  - **Root cause:** five Spring JVM starts exceeded the initial wait only.
  - **Fix:** waited for the existing shell; no code change.
  - **Verified:** all five reported BUILD SUCCESS.
- **Symptom:** initial manual crash attempts killed wrong PIDs or sampled after the 20-second handler completed.
  - **Investigated:** correlated worker startup PIDs with database `lease_owner` values.
  - **Root cause:** stale PID assumptions and delayed sampling.
  - **Fix:** used the exact owner PID and immediate 5-second crash sample.
  - **Verified:** owner 22821 was killed and the task stayed RUNNING with its old lease in the past.

## Known limitations

- No Step 3 reaper exists, so crashed or expired RUNNING tasks remain RUNNING.
- `timeout_seconds` stops renewal and interrupts the handler, but does not mark DEAD or fail the run.
- No retries or backoff exist.
- A handler that ignores interrupts keeps running, although its result is discarded.
- A handler finishing just after timeout but before the next heartbeat tick can still complete successfully.

## Scope confirmation

No migration, endpoint, Maven dependency, or response-shape change was added.
