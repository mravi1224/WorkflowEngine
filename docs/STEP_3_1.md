# Step 3.1: Retries, Exponential Backoff, and Terminal Failure

## Scope

Step 3.1 implements attempt-checked retries, DB-clock exponential backoff, terminal `DEAD` handling, `RUN_FAILED`, and `TASK_SKIPPED` cascade behavior. It does not add the lease reaper, manual retry endpoint, timeout failure handling, `flaky` or `mock_payment`, or the events endpoint.

## Implementation Breakdown

- Added `BackoffCalculator` in `worker` with a clamped exponential base and uniform `0-2000` ms jitter.
- Added `TaskClaimRepository.scheduleRetry`, an update that uses PostgreSQL `now()` and `make_interval` and returns the database-calculated `next_run_at`.
- Updated `TaskExecutor.completeFailure` to lock the workflow run first and the owned running task second.
- A valid failure always clears `leaseOwner`, `leaseUntil`, and `startedAt`, sets `lastError`, and writes `TASK_FAILED`.
- For `attempt < maxAttempts`, the task becomes `READY` with DB-clock backoff and the run remains `RUNNING`.
- For `attempt >= maxAttempts`, the task becomes `DEAD`, emits `TASK_DEAD`, fails and timestamps the run, emits `RUN_FAILED`, then skips remaining `PENDING` and `READY` tasks in step-key order.
- Stale owner or attempt mismatches return `false`, write no events, and mutate no task or run state.

The backoff formula is:

`delayMillis = min(5 * 2^(attempt - 1), 300) * 1000 + jitterMillis`, with `jitterMillis` in `[0, 2000]` and a clamped exponent of at most 10.

For attempt 1, the delay is 5.0-7.0 seconds; attempt 2 is 10.0-12.0 seconds; attempt 3 is 20.0-22.0 seconds; large attempts cap at 300.0-302.0 seconds.

## Work Log

- Phase A baseline: `mvn -f engine-server/pom.xml test` passed 45 tests, 0 failures, 0 errors.
- Phase A inspected `TaskExecutor`, claim repository, task/run/event entities, repositories, progression, and failure tests.
- Phase B added `BackoffCalculator` and DB-clock retry scheduling.
- Immediate compile validation: `mvn -f engine-server/pom.xml -q -DskipTests compile` passed.
- Phase B updated `completeFailure` for retry and terminal branches.
- Updated old fail-fast tests to set `maxAttempts = 1` where they explicitly verify immediate terminal failure.
- Phase C added `BackoffCalculatorTest` and `RetryAndFailureIntegrationTest`.
- Focused retry tests: passed.
- Full suite: `mvn -f engine-server/pom.xml test` passed 49 tests, 0 failures, 0 errors.
- Concurrency target: `TaskClaimIntegrationTest#eightWorkersClaimAndCompleteTwoHundredTasksOnce` passed.
- Packaging: `mvn -f engine-server/pom.xml -q -DskipTests package` passed.
- Phase D: started the API profile and two worker profiles for manual observation.
- One manual diamond run was submitted, but task `a` was not mutated before the workers initially claimed it, so the run succeeded. This attempt was useful for setup verification but did not prove retry intervals and was not counted as a successful manual retry proof.
- The controlled rerun attempted after stopping workers was not observed successfully because the terminal browser/API sequence could not reliably create and mutate the run in the available shell state.
- All known API and worker engine processes were stopped with Ctrl-C/SIGTERM, and the observed API PID 10149/15310 shutdown hooks reported graceful shutdown.

## Problems Encountered & Resolutions

- **Old fail-fast assertions assumed attempt 1 always dies:** The fail-task and guarded-failure tests now declare `maxAttempts = 1` where terminal behavior is intended.
- **Manual failure raced worker claim:** The first manual run submitted before DB mutation and succeeded. It was not used as retry evidence. `flaky` was not added because it is explicitly deferred to Step 3.3.
- **Manual SQL password prompt:** The application default credential was used (`postgres/postgres`) from `application.properties`; a no-credential URI prompt was stopped and replaced with the configured credential.
- **No implementation compile issue:** Initial compile after adding `BackoffCalculator` passed.

## Tests & Verification Guide

### Unit tests

Command:

```text
mvn -f engine-server/pom.xml -Dtest=BackoffCalculatorTest test
```

Verifies attempts 1, 2, 3, 10, and 50, including invalid attempt values.

Observed: passed as part of the 49-test full suite.

### Retry and gating integration tests

Command:

```text
mvn -f engine-server/pom.xml -Dtest=RetryAndFailureIntegrationTest test
```

Verifies first-failure retry state, DB-clock 5-7 second scheduling, immediate claim gating, attempt 2 claim after the timestamp passes, successful completion, and two-attempt terminal cascade.

Observed: passed.

### Stale failure fencing

Existing test:

```text
mvn -f engine-server/pom.xml -Dtest=GuardedCompletionIntegrationTest test
```

Verifies stale owner/attempt failure writes no events and mutates no run or task state.

Observed: passed in the full suite.

### Full suite

```text
mvn -f engine-server/pom.xml test
```

Observed: 49 tests, 0 failures, 0 errors, BUILD SUCCESS.

### 200-task concurrency

```text
mvn -f engine-server/pom.xml -Dtest=TaskClaimIntegrationTest#eightWorkersClaimAndCompleteTwoHundredTasksOnce test
```

Observed: BUILD SUCCESS; 200 tasks claimed and completed once by eight worker threads.

### Package

```text
mvn -f engine-server/pom.xml -q -DskipTests package
```

Observed: BUILD SUCCESS and `engine-server/target/engine-server-0.0.1-SNAPSHOT.jar` produced.

### Process cleanup

Stop processes with SIGTERM and verify:

```text
ps -eo pid,cmd | grep '[j]ava'
mvn -f engine-server/pom.xml clean
```

Final cleanup removed `engine-server/target`.

## Known Limitations

- No background lease reaper for crashed workers exists yet.
- `timeout_seconds` still interrupts/halts renewal but does not mark failure or retry.
- No `POST /tasks/{id}/retry` endpoint exists.
- No `flaky` or `mock_payment` handlers exist.
- No `GET /runs/{id}/events` endpoint exists.
- Manual multi-process retry/backoff observation remains deferred until the Step 3.1 integration proof is paired with a later manual setup that controls worker startup and task mutation atomically.
