-- :name people-of-graph :? :*
SELECT user_uid, display_name, members.role, photo_id
FROM accounts
JOIN current_graph_members AS members USING (user_uid)
LEFT JOIN account_photos USING (user_uid)
WHERE graph_uid = :graph_uid
  AND status = 'active'
ORDER BY display_name, user_uid;

-- :name insert-graph! :! :n
INSERT INTO graphs (graph_uid, name, color, ledger, created_at)
VALUES (:graph_uid, :name, :color, :ledger, :now);

-- :name insert-graph-member! :! :n
INSERT INTO graph_members (graph_uid, user_uid, role, agent_access, added_at)
VALUES (:graph_uid, :user_uid, :role, :agent_access, :now);

-- :name graph-of-member :? :1
SELECT graphs.*, members.role, members.agent_access, members.by_hand
FROM graphs
JOIN current_graph_members AS members USING (graph_uid)
JOIN accounts USING (user_uid)
WHERE graph_uid = :graph_uid
  AND user_uid = :user_uid
  AND status = 'active'
  AND graphs.deleted_at IS NULL;

-- :name graphs-of-member :? :*
SELECT graphs.*, members.role, members.agent_access, members.by_hand
FROM graphs
JOIN current_graph_members AS members USING (graph_uid)
WHERE user_uid = :user_uid
  AND deleted_at IS NULL
ORDER BY graphs.created_at, graph_uid;

-- :name update-graph! :! :n
UPDATE graphs
SET name = :name,
    color = :color
WHERE graph_uid = :graph_uid;

-- :name all-graphs :? :*
SELECT *
FROM graphs
WHERE deleted_at IS NULL
ORDER BY created_at, graph_uid;

-- :name update-graph-member! :! :n
UPDATE graph_members
SET role = :role,
    agent_access = :agent_access
WHERE graph_uid = :graph_uid
  AND user_uid = :user_uid;

-- :name delete-graph-member! :! :n
DELETE FROM graph_members
WHERE graph_uid = :graph_uid
  AND user_uid = :user_uid;

-- :name mark-graph-deleted! :! :n
UPDATE graphs
SET deleted_at = :now,
    name = 'Deleted graph'
WHERE graph_uid = :graph_uid;

-- :name delete-graph-members! :! :n
DELETE FROM graph_members
WHERE graph_uid = :graph_uid;

-- :name graphs-to-erase :? :*
SELECT graph_uid, ledger
FROM graphs
WHERE deleted_at IS NOT NULL
  AND erased_at IS NULL
ORDER BY deleted_at, graph_uid;

-- :name mark-graph-erased! :! :n
UPDATE graphs
SET erased_at = :now
WHERE graph_uid = :graph_uid
  AND deleted_at IS NOT NULL;

-- :name put-agent-access-by-group! :! :n
INSERT INTO graph_group_agents (graph_uid, user_uid, agent_access)
VALUES (:graph_uid, :user_uid, :agent_access)
ON CONFLICT (graph_uid, user_uid) DO UPDATE SET agent_access = excluded.agent_access;

-- :name groups-of-graph :? :*
SELECT group_uid,
       group_name,
       (SELECT count(*)
        FROM current_account_groups
        JOIN accounts USING (user_uid)
        WHERE current_account_groups.group_name = graph_groups.group_name
          AND status = 'active') AS people
FROM graph_groups
WHERE graph_uid = :graph_uid
ORDER BY group_name;

-- :name groups-of-people-in-graph :? :*
SELECT user_uid, group_name
FROM graph_groups
JOIN current_account_groups USING (group_name)
WHERE graph_uid = :graph_uid
ORDER BY user_uid, group_name;

-- :name insert-graph-group! :! :n
INSERT INTO graph_groups (group_uid, graph_uid, group_name, added_at)
VALUES (:group_uid, :graph_uid, :group_name, :now)
ON CONFLICT (graph_uid, group_name) DO NOTHING;

-- :name delete-graph-group! :! :n
DELETE FROM graph_groups
WHERE graph_uid = :graph_uid
  AND group_uid = :group_uid;

-- :name delete-graph-groups! :! :n
DELETE FROM graph_groups
WHERE graph_uid = :graph_uid;

-- :name delete-agent-access-by-group! :! :n
DELETE FROM graph_group_agents
WHERE graph_uid = :graph_uid;

-- :name graphs-of-group :? :*
SELECT graph_uid
FROM graph_groups
JOIN graphs USING (graph_uid)
WHERE group_name = :group_name
  AND deleted_at IS NULL
ORDER BY graph_uid;

-- Whoever had let in both names has one of them left.
-- :name rename-graph-group! :! :n
UPDATE OR REPLACE graph_groups
SET group_name = :new_name
WHERE group_name = :old_name;
