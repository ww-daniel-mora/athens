-- Tasks are an ordinary user-defined type now (ADR-0008), always available,
-- so the instance-wide :tasks flag is gone.
ALTER TABLE instance_features DROP COLUMN tasks;
