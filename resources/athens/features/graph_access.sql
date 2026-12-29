-- :name people-of-graph :? :*
SELECT user_uid, display_name
FROM accounts JOIN graph_members USING (user_uid)
WHERE graph_uid = :graph_uid
  AND status = 'active'
ORDER BY display_name, user_uid;

-- :name insert-graph! :! :n
INSERT INTO graphs (graph_uid, name, color, ledger, created_at)
VALUES (:graph_uid, :name, :color, :ledger, :now);

-- :name insert-graph-member! :! :n
INSERT INTO graph_members (graph_uid, user_uid, role, added_at)
VALUES (:graph_uid, :user_uid, :role, :now);

-- :name graph-of-member :? :1
SELECT graphs.*, graph_members.role
FROM graphs
JOIN graph_members USING (graph_uid)
JOIN accounts USING (user_uid)
WHERE graph_uid = :graph_uid
  AND user_uid = :user_uid
  AND status = 'active';

-- :name graphs-of-member :? :*
SELECT graphs.*, graph_members.role
FROM graphs
JOIN graph_members USING (graph_uid)
WHERE user_uid = :user_uid
ORDER BY graphs.created_at, graph_uid;

-- :name update-graph! :! :n
UPDATE graphs
SET name = :name,
    color = :color
WHERE graph_uid = :graph_uid;
