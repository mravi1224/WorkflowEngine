# Distributed Workflow Engine Build Guide

**Dec 8, 2026 — Ravi**

## How to use this with coding agents

This guide is the single source of truth for the project, so any agent can continue where the last one stopped. Export it as Markdown, save it as `docs/GUIDE.md` in your repository, and commit it.

Paste this at the start of every new agent session:

```text
Read docs/GUIDE.md and docs/PROGRESS.md fully before doing anything.
We are on step: <step number>.

Rules:
Follow the schema, states, APIs and rules in the guide. Ask before changing them.
Do only the current step. Do not add Kafka, Redis, gRPC or extra features.
Explain your plan first, then make small changes with tests.
I write the claim, retry and state logic myself. Review it; do not rewrite it unasked.
Before the session ends, update docs/PROGRESS.md.
```

Commit after every working change. If an agent hits its limit midway, the next one can read the Git diff and the progress file.

---

## Goal, scope and stack

Build an engine that runs multi-step workflows across several worker processes and still finishes them when a worker crashes. The target is one month, December 9 to January 7, at about 25 hours a week.

| Term | Meaning |
| :--- | :--- |
| **Workflow definition** | The steps and their dependencies, as JSON |
| **Run** | One execution of a definition |
| **Task** | One step inside a run |
| **Handler** | Java code that performs a task |
| **Worker** | A process that claims and executes tasks |
| **Lease** | Temporary ownership of a task, with an expiry time |

* **In scope:** dependency graphs, multiple workers, leases, heartbeats, retries, timeouts, dead tasks, idempotency, event history, a small dashboard.
* **Later:** sagas, outbox, multiple schedulers, leader election, sharding, Kafka, Redis, gRPC.
* **Stack:** Java 21, Spring Boot (Web, Data JPA, Validation, Actuator), PostgreSQL, Flyway, JUnit, React with Vite.
* **Dev environment:** GitHub Codespaces on a 2-core machine, with PostgreSQL running inside it. The Testing section lists the quota limits.
* **Delivery guarantee:** tasks run at least once, never promised exactly once. Handlers must therefore be safe to repeat.

---

## Architecture and workflows

PostgreSQL holds all state and also acts as the queue, so any process can die without losing work. One codebase runs with two Spring profiles: `api` and `worker`.

```text
           React dashboard
                  │ REST
                  ▼
     API process (profile: api)
   accepts definitions and runs
    reaper: recovers expired leases
                  │
                  ▼
  PostgreSQL (state, queue, history)
                  ▲
                  │
  Worker processes (profile: worker) x 3
    claim, heartbeat, execute, report
```

### Normal run
1. `submit definition -> validate graph -> start run`
2. `tasks with no dependencies = READY, others = PENDING`
3. `worker claims a READY task = RUNNING`
4. `handler succeeds = SUCCEEDED`
5. `children whose parents all succeeded = READY`
6. `all tasks succeeded = run SUCCEEDED`

### Failure and recovery
* `handler error, timeout or expired lease`
  * **attempts left? yes** `-> READY again after a backoff delay`
  * **attempts left? no** `-> task DEAD, run FAILED, PENDING and READY tasks = SKIPPED`

### Task states

| From | To | When |
| :--- | :--- | :--- |
| `PENDING` | `READY` | All parents succeeded |
| `READY` | `RUNNING` | A worker claims it |
| `RUNNING` | `SUCCEEDED` | The current owner reports success |
| `RUNNING` | `READY` | Failed with attempts left |
| `RUNNING` | `DEAD` | Failed with no attempts left |
| `PENDING` or `READY` | `SKIPPED` | The run failed |
| `SKIPPED` | `PENDING` | Manual retry of the dead task |
| `DEAD` | `READY` | Manual retry |

Run states are `RUNNING`, `SUCCEEDED` and `FAILED`. A manual retry moves `FAILED` back to `RUNNING`.

---

## Data model and API contract

Six tables are enough. Put this in `V1__init.sql`.

```sql
create table workflow_definition (
    id uuid primary key,
    name text not null,
    version int not null,
    spec jsonb not null,
    created_at timestamptz not null default now(),
    unique (name, version)
);

create table workflow_run (
    id uuid primary key,
    definition_id uuid not null references workflow_definition(id),
    status text not null,
    created_at timestamptz not null default now(),
    finished_at timestamptz
);

create table task_run (
    id uuid primary key,
    run_id uuid not null references workflow_run(id),
    step_key text not null,
    handler text not null,
    input jsonb,
    output jsonb,
    status text not null,
    attempt int not null default 0,
    max_attempts int not null default 3,
    timeout_seconds int not null default 60,
    next_run_at timestamptz not null default now(),
    started_at timestamptz,
    lease_owner text,
    lease_until timestamptz,
    last_error text,
    unique (run_id, step_key)
);

create index idx_task_ready on task_run (next_run_at) where status = 'READY';
create index idx_task_lease on task_run (lease_until) where status = 'RUNNING';

create table task_dependency (
    run_id uuid not null references workflow_run(id),
    step_key text not null,
    depends_on text not null,
    primary key (run_id, step_key, depends_on)
);

create table task_event (
    id bigserial primary key,
    run_id uuid not null,
    task_id uuid,
    type text not null,
    attempt int,
    payload jsonb,
    created_at timestamptz not null default now()
);

create table side_effect (
    idempotency_key text primary key,
    result jsonb,
    created_at timestamptz not null default now()
);
```

### Example definition

```json
{
  "name": "order",
  "steps": [
    { "key": "stock", "handler": "log" },
    { "key": "payment", "handler": "mock_payment", "maxAttempts": 5 },
    { "key": "email", "handler": "log", "dependsOn": ["stock", "payment"] }
  ]
}
```

### API endpoints

| Method and path | Purpose | Result |
| :--- | :--- | :--- |
| `POST /workflows` | Save a definition | `201` with id, or `400` if invalid |
| `POST /workflows/{id}/runs` | Start a run | `201` with run id |
| `GET /runs` | List runs | Id, status, times |
| `GET /runs/{id}` | Run details | Tasks, states, dependencies |
| `GET /runs/{id}/events` | History | Events in order |
| `POST /tasks/{id}/retry` | Revive a DEAD task | `200`, or `409` if not DEAD |

**Demo handlers:** `log`, `sleep`, `flaky` (fails a set number of times) and `mock_payment` (uses the `side_effect` table).

---

## Core algorithms and rules

Correctness rests on short transactions and on checking ownership at every write. Never hold a transaction open while a handler runs.

1. **Validate the graph.** Reject duplicate keys, unknown dependencies and unknown handlers. Run Kahn's algorithm: if it cannot visit every step, there is a cycle.
2. **Claim a task in one statement:**

```sql
update task_run
set status = 'RUNNING',
    lease_owner = :worker,
    lease_until = now() + interval '30 seconds',
    started_at = now(),
    attempt = attempt + 1
where id = (
    select id from task_run
    where status = 'READY' and next_run_at <= now()
    order by next_run_at
    for update skip locked
    limit 1
)
returning *;
```

3. **Heartbeat every 10 seconds, without extending past the timeout:**

```sql
update task_run
set lease_until = now() + interval '30 seconds'
where id = :id
  and status = 'RUNNING'
  and lease_owner = :worker
  and attempt = :attempt
  and now() < started_at + make_interval(secs => timeout_seconds);
```

If no row changes, the worker has lost the task and must stop and discard its result.

4. **Complete a task in one transaction:**
   1. Lock the `workflow_run` row with `select ... for update`.
   2. Update the task only if status is `RUNNING` and owner and attempt still match.
   3. If it succeeded and the run is `RUNNING`, move eligible children to `READY`.
   4. If every task succeeded, mark the run `SUCCEEDED`.
   5. Insert the event.

   *The run lock matters. Without it, two parents finishing together may each miss the other, leaving the child `PENDING` forever.*

5. **Reaper.** Every 5 seconds in the API process, find `RUNNING` tasks with `lease_until < now()`. Lock the run, recheck the lease, then retry or mark `DEAD`.
6. **Backoff.** Delay in seconds $= \min(5 \times 2^{\text{attempt}-1}, 300)$, plus a random 0–2 seconds.
7. **Idempotency.** Use the task id as the key, since it stays the same across attempts. `mock_payment` inserts into `side_effect` with `on conflict do nothing`; an existing row means it already charged. A real external service must accept the same key.
8. **Manual retry.** Raise `max_attempts` instead of resetting `attempt`, so an old worker can never match a newer attempt. Restore `SKIPPED` tasks to `PENDING`.
9. **Events.** Write each state change and its event in the same transaction: `RUN_STARTED`, `TASK_READY`, `TASK_CLAIMED`, `TASK_SUCCEEDED`, `TASK_FAILED`, `TASK_DEAD`, `TASK_SKIPPED`, `RUN_SUCCEEDED`, `RUN_FAILED`.

---

## Why Kafka, Redis and gRPC are left out

Each tool solves a problem this project does not have yet. Add one only after a measurement shows its problem, and put it on your resume only if you built it.

| Tool | What it does | Usual reason to add it | Where it would fit here | Why it waits |
| :--- | :--- | :--- | :--- | :--- |
| **Kafka** | Stores an ordered, replayable log of events that many consumers read independently | Very high event rates, or several services reacting to the same events | Publishing `task_event` rows to other consumers, or replacing the Postgres queue | PostgreSQL with `SKIP LOCKED` handles the load of this project, and Kafka adds brokers to run |
| **Redis** | Keeps data in memory for fast reads, expiring keys, locks and counters | Caching hot reads, rate limits, delay queues, short-lived locks | Caching run status for the dashboard, delayed retries, leader election | PostgreSQL is already the single source of truth, and a second store can disagree with it |
| **gRPC** | Calls typed methods between services over HTTP/2 with Protobuf | Fast, strictly typed calls between services, streaming, many languages | Workers claim and report tasks through a scheduler service, so they need no database credentials | Workers sharing one database is simpler, and REST is enough for the dashboard |

**Rule of thumb:** Kafka and Redis bring new failure modes. A message can reach Kafka while the database write fails, so you would need the outbox pattern first. That is why they come after the core works.

---

## Step by step build plan

Do the steps in order and move on only when the check passes.

### Step 0: Setup (December 9)
1. Create a GitHub repository named `flowengine` and open it in a codespace on a 2-core machine.
2. Open the Command Palette, run `"Codespaces: Add Dev Container Configuration Files"`, choose the Java and PostgreSQL template with Java 21, then rebuild the container. Template names can change slightly, so pick the closest match.
3. If you skip the template, install PostgreSQL with `sudo apt-get install -y postgresql` and start it with `sudo service postgresql start`.
4. Run `node -v` and install Node.js 20 or newer if it is missing.
5. Generate the project at `start.spring.io` with Web, JPA, Validation, Actuator, Flyway and the PostgreSQL driver, unzip it into the repository, and create database `flowengine`.
6. Create `docs/GUIDE.md` and `docs/PROGRESS.md`, then commit and push.

* **Check:** the app starts and connects to the database.

### Step 1: Single-process engine (December 9–15)
1. Write graph validation with unit tests.
2. Add the migration, entities and repositories. Packages: `api`, `engine`, `worker`, `handler`, `persistence`.
3. Build the create, start and get APIs.
4. Add the handler interface and the `log` and `sleep` handlers.
5. Add a `@Scheduled` loop that runs `READY` tasks one at a time in the same app.

* **Check:** in the `order` workflow, `email` starts only after both parents succeed; a cycle returns `400`.
* **Agent prompt:** `"Do Step 1. Start with graph validation and its tests. Show the plan before coding."`

### Step 2: Separate workers (December 16–22)
1. Split into `api` and `worker` profiles.
2. Replace the loop with the claim query.
3. Add heartbeats and the completion transaction.
4. Give each worker a unique id and start three.

* **Check:** 100 tasks finish with 3 workers, with exactly one `TASK_CLAIMED` event per task and no failures.
* **Agent prompt:** `"Do Step 2. Review my claim and completion code for race conditions and write a concurrency test."`

### Step 3: Failures and history (December 23–29)
1. Add the reaper, retries, backoff and timeouts.
2. Add `DEAD` and `SKIPPED` handling and manual retry.
3. Add the `flaky` and `mock_payment` handlers.
4. Complete event writing and the events API.

* **Check:** kill a worker during a task and the run still succeeds. A crash after payment leaves one `side_effect` row.
* **Agent prompt:** `"Do Step 3. Write tests for each failure case in the testing section."`

### Step 4: Dashboard and proof (December 30 – January 7)
1. React pages: run list, run detail with task states and events, retry button.
2. Refresh by polling every 2 seconds.
3. Load test and record tasks per second and p95 completion time.
4. Deploy, record a demo video and write the README.

* **Check:** a stranger can start a run and watch it from the README instructions.
* **Agent prompt:** `"Do Step 4. Build a minimal dashboard against the existing APIs without changing the engine."`

---

## Testing, laptop tips and study list

The failure tests are the proof that the engine works, so keep them even if the dashboard shrinks.

| Failure case | Expected result |
| :--- | :--- |
| Worker killed mid-task | Lease expires and another worker finishes it |
| Old worker reports late | Its update changes no rows |
| Two parents finish together | Child becomes `READY` once |
| Handler fails twice, then works | Succeeds on attempt 3 |
| Handler always fails | Task `DEAD`, run `FAILED` |
| Task exceeds its timeout | Lease lapses and the task is retried |
| API restarts during a run | Run continues |

Run concurrency tests against real PostgreSQL, not H2. Use a separate local test database, or Testcontainers, which works in a codespace when Docker is available.

### Codespaces setup
A free GitHub account includes 120 core-hours and 15 GB-months of storage each month, and GitHub Pro includes 180 core-hours (GitHub billing docs). Core-hours are running time multiplied by the number of cores, so a 2-core machine gives 60 hours on the free plan and 90 on Pro.

* Use a 2-core machine for coding and run each worker with `-Xmx256m`.
* Stop the codespace when you finish. It also stops after its idle timeout, 30 minutes by default.
* Switch to a 4-core machine only for the load test in Step 4.
* Keep one codespace and delete old ones, because storage is billed by the hour.
* Commit and push often. The repository holds the guide and progress file, so any agent can continue.
* Start the dashboard on port 5173 and open it from the Ports tab. Keep the port private.
* At 25 hours a week you would need about 100 hours a month. That exceeds the free plan, so claim GitHub Pro through GitHub Education if you are eligible, or pay about $0.18 per extra hour on a 2-core machine.
* Do thinking, reading and study outside the codespace to save hours.

### Study list

| Study before | Topics |
| :--- | :--- |
| **Step 1** | Topological sort (LeetCode 207, 210), SQL keys and indexes, JPA, transactions, Flyway |
| **Step 2** | Isolation levels, row locks, `SKIP LOCKED`, leases, heartbeats, Java executors |
| **Step 3** | Delivery guarantees, idempotency, exponential backoff, fencing |
| **Step 4** | React polling, load testing with k6, percentiles, deployment |

**References:** PostgreSQL documentation (concurrency control), Spring guides, and *Designing Data-Intensive Applications* by Martin Kleppmann.

---

## Progress log and handoff

Keep `docs/PROGRESS.md` current so a new agent knows exactly where to resume. Start it with this template.

```markdown
# Progress

Current step: 0
Last working commit:

## Done

## In progress (file and what is left)

## Known bugs

## Decisions made and why

## Next task

Milestones:
- Step 0: project runs and connects to the database
- Step 1: single-process engine passes its check
- Step 2: three workers pass the 100-task test
- Step 3: all failure cases pass
- Step 4: deployed with demo and README
```