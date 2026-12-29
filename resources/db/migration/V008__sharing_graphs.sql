-- What the agents of a person may do in a graph, which that person decides. 'write'
-- includes 'read'.
ALTER TABLE graph_members
    ADD COLUMN agent_access TEXT NOT NULL DEFAULT 'none' CHECK (agent_access IN ('none', 'read', 'write'));

-- Until now every token could use the first graph.
UPDATE graph_members SET agent_access = 'write' WHERE graph_uid = 'first';

-- The graph that whoever accepts the invite is in. NULL for the first one.
ALTER TABLE invites
    ADD COLUMN graph_uid TEXT REFERENCES graphs(graph_uid);
