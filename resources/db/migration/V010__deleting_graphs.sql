-- A deleted graph is nobody's at once. Its row stays, as invites refer to it, and so that what
-- the graph kept elsewhere can still be deleted when that did not work the first time.
ALTER TABLE graphs ADD COLUMN deleted_at TEXT;

-- When its log, vectors, snapshots and files were deleted.
ALTER TABLE graphs ADD COLUMN erased_at TEXT;
