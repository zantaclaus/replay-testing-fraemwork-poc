-- One row for each replay. The App keeps no recorded data here: only what was asked, the state and the counts.
-- Times are milliseconds since 1970 in UTC, so every database reads them the same way.
create table replays (
    id               varchar(32)   not null primary key,
    image_repository varchar(255)  not null,
    image_tag        varchar(128)  not null,
    image_digest     varchar(80)   not null,
    handler          varchar(128)  not null,
    from_hour        varchar(10)   not null,
    to_hour          varchar(10)   not null,
    state            varchar(16)   not null,
    failure          varchar(1000),
    created_at_ms    bigint        not null,
    started_at_ms    bigint,
    finished_at_ms   bigint,
    runs             bigint,
    runs_match       bigint,
    runs_expected    bigint,
    runs_mismatch    bigint,
    runs_couldnt     bigint
);

create index replays_by_time on replays (created_at_ms);

create index replays_by_state on replays (state);
