-- :name instance-features :? :1
SELECT queries, reactions, notifications, properties, cover_photo, comments
FROM instance_features
WHERE id = 1;

-- :name update-instance-features! :! :n
UPDATE instance_features
SET queries = :queries,
    reactions = :reactions,
    notifications = :notifications,
    properties = :properties,
    cover_photo = :cover_photo,
    comments = :comments
WHERE id = 1;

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
