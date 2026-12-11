-- Who started a replay. The demo has no login yet, so this is the name from the setting replayApp.user.name.
-- A replay from before this column has no name.
alter table replays add column started_by varchar(200);

-- How many hours of the time range were in the App already when the pull started.
-- With it, the App can tell how many of the missing hours are pulled so far.
alter table replays add column hours_present int;
