CREATE TABLE instance_features (
    id            INTEGER PRIMARY KEY CHECK (id = 1),
    tasks         INTEGER NOT NULL DEFAULT 0 CHECK (tasks IN (0, 1)),
    queries       INTEGER NOT NULL DEFAULT 0 CHECK (queries IN (0, 1)),
    reactions     INTEGER NOT NULL DEFAULT 0 CHECK (reactions IN (0, 1)),
    notifications INTEGER NOT NULL DEFAULT 0 CHECK (notifications IN (0, 1)),
    properties    INTEGER NOT NULL DEFAULT 0 CHECK (properties IN (0, 1)),
    cover_photo   INTEGER NOT NULL DEFAULT 0 CHECK (cover_photo IN (0, 1))
);

INSERT INTO instance_features (id) VALUES (1);
