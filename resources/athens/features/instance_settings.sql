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
