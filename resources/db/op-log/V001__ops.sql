-- Every change ever made to one graph, in order. This is the record; whatever
-- else holds the graph can be rebuilt from it.
CREATE TABLE ops (
  seq  INTEGER PRIMARY KEY AUTOINCREMENT,
  id   TEXT    NOT NULL UNIQUE,
  data TEXT    NOT NULL
) STRICT;

CREATE TRIGGER ops_are_never_changed BEFORE UPDATE ON ops
BEGIN
  SELECT RAISE(ABORT, 'the op log is append-only');
END;

CREATE TRIGGER ops_are_never_removed BEFORE DELETE ON ops
BEGIN
  SELECT RAISE(ABORT, 'the op log is append-only');
END;
