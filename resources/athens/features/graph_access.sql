-- :name people-of-graph :? :*
SELECT user_uid, display_name, graph_members.role
FROM accounts JOIN graph_members USING (user_uid)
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
SELECT graphs.*, graph_members.role, graph_members.agent_access
FROM graphs
JOIN graph_members USING (graph_uid)
JOIN accounts USING (user_uid)
WHERE graph_uid = :graph_uid
  AND user_uid = :user_uid
  AND status = 'active'
  AND deleted_at IS NULL;

-- :name graphs-of-member :? :*
SELECT graphs.*, graph_members.role, graph_members.agent_access
FROM graphs
JOIN graph_members USING (graph_uid)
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
