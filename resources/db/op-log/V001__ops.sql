-- Every change ever made to one graph, in order. This is the record; whatever
-- else holds the graph can be rebuilt from it.
CREATE TABLE ops (
  seq  INTEGER PRIMARY KEY AUTOINCREMENT,
  id   TEXT    NOT NULL UNIQUE,
  data TEXT    NOT NULL
) STRICT;

-- Which log this is. Sequence numbers only mean something within one log, so a
-- client that knows another log starts over.
CREATE TABLE log (
  id TEXT NOT NULL
) STRICT;

INSERT INTO log (id) VALUES (lower(hex(randomblob(16))));

CREATE TRIGGER ops_are_never_changed BEFORE UPDATE ON ops
BEGIN
  SELECT RAISE(ABORT, 'the op log is append-only');
END;

CREATE TRIGGER ops_are_never_removed BEFORE DELETE ON ops
BEGIN
  SELECT RAISE(ABORT, 'the op log is append-only');
END;
