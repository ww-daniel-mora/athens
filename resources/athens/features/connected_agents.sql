-- :name connected-agent :? :1
SELECT name, access, last_used_at
FROM connected_agents
WHERE user_uid = :user_uid AND client = :client;

-- :name save-connected-agent! :! :n
INSERT INTO connected_agents (user_uid, client, name, access, last_used_at)
VALUES (:user_uid, :client, :name, :access, :now)
ON CONFLICT (user_uid, client) DO UPDATE
SET name = excluded.name, access = excluded.access, last_used_at = excluded.last_used_at;

-- :name connected-agents-since :? :*
SELECT client, name, access, last_used_at
FROM connected_agents
WHERE user_uid = :user_uid AND last_used_at >= :since
ORDER BY last_used_at DESC, client;
