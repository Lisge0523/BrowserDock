-- M6 · C5 Profile 元信息表（PostgreSQL / dev+formal）
-- 本地 H2 的等价建表已放在 db/schema.sql；本文件只给 PostgreSQL 用。
-- 登录态密文不存这里，存对象存储 profiles/{projectId}/{profileId}/v{version}.json.enc。

create table if not exists profile (
    id                varchar(40)  primary key,
    project_id        varchar(64)  not null,
    name              varchar(128) not null,
    site              varchar(255),
    status            varchar(16)  not null default 'UNVERIFIED',
    current_version   integer      not null default 1,
    key_version       integer      not null default 1,
    created_by        varchar(64),
    created_at        timestamptz  not null default now(),
    updated_at        timestamptz  not null default now(),
    last_verified_at  timestamptz,
    last_used_at      timestamptz,
    deleted_at        timestamptz
);

create index if not exists ix_profile_project_name
    on profile (project_id, name);

create index if not exists ix_profile_project_status
    on profile (project_id, status);
