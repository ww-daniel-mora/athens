-- The graphs of this installation, and who is in each. A graph's own content is in the
-- ledger, and never here.
CREATE TABLE graphs (
    graph_uid   TEXT PRIMARY KEY NOT NULL,
    name        TEXT NOT NULL CHECK (length(trim(name)) > 0),
    color       TEXT NOT NULL,
    -- NULL for the first graph, whose ledger is the one in the configuration.
    ledger      TEXT UNIQUE,
    created_at  TEXT NOT NULL,
    CHECK ((graph_uid = 'first') = (ledger IS NULL))
);

CREATE TABLE graph_members (
    graph_uid  TEXT NOT NULL REFERENCES graphs(graph_uid),
    user_uid   TEXT NOT NULL REFERENCES accounts(user_uid),
    role       TEXT NOT NULL CHECK (role IN ('owner', 'member')),
    added_at   TEXT NOT NULL,
    PRIMARY KEY (graph_uid, user_uid)
);

CREATE INDEX graph_members_user_idx ON graph_members (user_uid);

-- The graph that was there before. Everyone with an account was in it. Times are sorted as
-- text, so they have a fraction as those of Athens do: 'Z' comes after '.'.
INSERT INTO graphs (graph_uid, name, color, ledger, created_at)
VALUES ('first', 'Athens', 'blue', NULL, strftime('%Y-%m-%dT%H:%M:%S.000Z', 'now'));

INSERT INTO graph_members (graph_uid, user_uid, role, added_at)
SELECT 'first', user_uid, CASE role WHEN 'admin' THEN 'owner' ELSE 'member' END, strftime('%Y-%m-%dT%H:%M:%S.000Z', 'now')
FROM accounts;
