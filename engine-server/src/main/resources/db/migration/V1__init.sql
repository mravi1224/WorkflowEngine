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
