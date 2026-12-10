-- M6 · C6 评测表（PostgreSQL）
-- 本地默认 H2 用 ddl-auto=create-drop，不会执行本文件；本文件给 dev/formal PostgreSQL 用。

create table eval_run (
    id                varchar(40)  primary key,
    project_id        varchar(64)  not null,
    taskset_version   varchar(64)  not null,
    subset_id         varchar(64)  not null,
    model_version     varchar(64)  not null,
    prompt_version    varchar(64)  not null,
    mode              varchar(8)   not null,
    status            varchar(16)  not null default 'QUEUED',
    max_steps         integer,
    max_budget        numeric(12,4),
    task_ids          jsonb,
    total_tasks       integer      not null default 0,
    finished_tasks    integer      not null default 0,
    created_by        varchar(64),
    created_at        timestamptz  not null default now(),
    started_at        timestamptz,
    finished_at       timestamptz,
    constraint ck_eval_run_mode check (mode in ('dev', 'formal')),
    constraint ck_eval_run_status check (
        status in ('QUEUED', 'RUNNING', 'SUCCEEDED', 'FAILED', 'CANCELLED')
    ),
    constraint ck_eval_run_counts check (total_tasks >= 0 and finished_tasks >= 0)
);

create index ix_eval_run_project_created
    on eval_run (project_id, created_at desc);

create index ix_eval_run_status
    on eval_run (status);

create table eval_task (
    id                varchar(40)  primary key,
    run_id            varchar(40)  not null references eval_run (id) on delete cascade,
    task_id           varchar(128) not null,
    task_version      varchar(64),
    status            varchar(16)  not null default 'QUEUED',
    attempt           integer      not null default 0,
    started_at        timestamptz,
    finished_at       timestamptz,
    constraint ck_eval_task_status check (
        status in ('QUEUED', 'RUNNING', 'SUCCEEDED', 'FAILED', 'ERROR', 'CANCELLED')
    ),
    constraint ck_eval_task_attempt check (attempt >= 0),
    constraint uq_eval_task_run_task unique (run_id, task_id)
);

create index ix_eval_task_run_status
    on eval_task (run_id, status);

create table eval_result (
    id                varchar(40)  primary key,
    task_pk           varchar(40)  not null unique references eval_task (id) on delete cascade,
    run_id            varchar(40)  not null references eval_run (id) on delete cascade,
    outcome           varchar(16)  not null,
    failure_category  varchar(32)  not null default 'NONE',
    judge_source      varchar(16),
    steps             integer,
    latency_ms        integer,
    token_in          integer,
    token_out         integer,
    cached_tokens     integer,
    cost              numeric(12,6),
    trajectory_key    varchar(512),
    screenshot_key    varchar(512),
    created_at        timestamptz  not null default now(),
    constraint ck_eval_result_outcome check (outcome in ('SUCCESS', 'FAILED', 'ERROR')),
    constraint ck_eval_result_failure check (
        failure_category in (
            'NONE', 'MODEL_ACTION_ERROR', 'SELECTOR_NOT_FOUND', 'TIMEOUT',
            'BUDGET_EXCEEDED', 'ENV_ERROR', 'JUDGE_UNCERTAIN',
            'CONTROL_CONFLICT', 'LOGIN_REQUIRED'
        )
    ),
    constraint ck_eval_result_judge check (
        judge_source is null or judge_source in ('OFFICIAL', 'WEBJUDGE', 'HUMAN')
    )
);

create index ix_eval_result_run_outcome
    on eval_result (run_id, outcome);

create index ix_eval_result_run_failure
    on eval_result (run_id, failure_category);
