-- Login sessions. The cookie holds the token; only its hash is stored.
CREATE TABLE sessions (
  token_hash TEXT PRIMARY KEY,
  data       TEXT NOT NULL,
  expires_at TEXT NOT NULL
) STRICT;

CREATE INDEX sessions_expires_at ON sessions (expires_at);
