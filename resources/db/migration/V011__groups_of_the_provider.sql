-- What the provider of single sign-on said about an account when it last signed in. A row
-- counts until it expires.
CREATE TABLE account_groups (
    user_uid    TEXT NOT NULL REFERENCES accounts(user_uid),
    group_name  TEXT NOT NULL,
    expires_at  TEXT NOT NULL,
    PRIMARY KEY (user_uid, group_name)
);

CREATE INDEX account_groups_name_idx ON account_groups (group_name);

-- The group whose people are admins, from the configuration. At most one row.
CREATE TABLE admin_group (
    group_name  TEXT PRIMARY KEY NOT NULL
);

-- The groups that an owner let into a graph.
CREATE TABLE graph_groups (
    group_uid   TEXT PRIMARY KEY NOT NULL,
    graph_uid   TEXT NOT NULL REFERENCES graphs(graph_uid),
    group_name  TEXT NOT NULL,
    added_at    TEXT NOT NULL,
    UNIQUE (graph_uid, group_name)
);

CREATE INDEX graph_groups_name_idx ON graph_groups (group_name);

-- What the agents of someone who is in a graph only through a group may do there. For
-- those added by hand it is in graph_members.
CREATE TABLE graph_group_agents (
    graph_uid     TEXT NOT NULL REFERENCES graphs(graph_uid),
    user_uid      TEXT NOT NULL REFERENCES accounts(user_uid),
    agent_access  TEXT NOT NULL CHECK (agent_access IN ('none', 'read', 'write')),
    PRIMARY KEY (graph_uid, user_uid)
);

CREATE VIEW current_account_groups AS
SELECT user_uid, group_name
FROM account_groups
WHERE expires_at > strftime('%Y-%m-%dT%H:%M:%fZ', 'now');

-- Each account with the role that counts now. `role` is the one that was given by hand.
CREATE VIEW current_accounts AS
SELECT accounts.*,
       EXISTS (SELECT 1
               FROM current_account_groups
               JOIN admin_group USING (group_name)
               WHERE current_account_groups.user_uid = accounts.user_uid) AS admin_by_group
FROM accounts;

-- Everyone who is in a graph now, each once. Worked out each time, so that it is never
-- behind the groups. Agents could always use the first graph.
CREATE VIEW current_graph_members AS
SELECT graph_uid, user_uid, role, agent_access, 1 AS by_hand
FROM graph_members
UNION ALL
SELECT DISTINCT graph_groups.graph_uid,
                current_account_groups.user_uid,
                'member',
                coalesce(graph_group_agents.agent_access,
                         CASE graph_groups.graph_uid WHEN 'first' THEN 'write' ELSE 'none' END),
                0
FROM graph_groups
JOIN current_account_groups USING (group_name)
LEFT JOIN graph_group_agents
       ON graph_group_agents.graph_uid = graph_groups.graph_uid
      AND graph_group_agents.user_uid = current_account_groups.user_uid
WHERE NOT EXISTS (SELECT 1
                  FROM graph_members
                  WHERE graph_members.graph_uid = graph_groups.graph_uid
                    AND graph_members.user_uid = current_account_groups.user_uid);
