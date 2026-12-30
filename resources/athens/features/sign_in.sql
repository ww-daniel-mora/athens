-- :name session-by-token-hash :? :1
SELECT *
FROM sessions
WHERE token_hash = :token_hash
  AND expires_at > :now;

-- :name insert-session! :! :n
INSERT INTO sessions (token_hash, data, expires_at)
VALUES (:token_hash, :data, :expires_at);

-- :name update-session! :! :n
UPDATE sessions
SET data = :data
WHERE token_hash = :token_hash
  AND expires_at > :now;

-- :name delete-session! :! :n
DELETE FROM sessions
WHERE token_hash = :token_hash;

-- :name delete-expired-sessions! :! :n
DELETE FROM sessions
WHERE expires_at <= :now;

-- :name all-sessions :? :*
SELECT token_hash, data
FROM sessions;
