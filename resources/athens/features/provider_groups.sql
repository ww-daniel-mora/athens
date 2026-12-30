-- :name groups-of-account :? :*
SELECT group_name
FROM current_account_groups
WHERE user_uid = :user_uid
ORDER BY group_name;

-- :name groups-of-directory :? :*
SELECT group_name
FROM provisioned_groups
WHERE EXISTS (SELECT 1 FROM groups_from_directory)
ORDER BY group_name;

-- :name insert-account-group! :! :n
INSERT INTO account_groups (user_uid, group_name, expires_at)
VALUES (:user_uid, :group_name, strftime('%Y-%m-%dT%H:%M:%fZ', 'now', '+' || :days || ' days'));

-- :name delete-groups-of-account! :! :n
DELETE FROM account_groups
WHERE user_uid = :user_uid;

-- :name delete-all-account-groups! :! :n
DELETE FROM account_groups;

-- :name delete-admin-group! :! :n
DELETE FROM admin_group;

-- :name insert-admin-group! :! :n
INSERT INTO admin_group (group_name)
VALUES (:group_name);

-- :name count-groups-of-directory! :! :n
INSERT INTO groups_from_directory (id)
VALUES (1);

-- :name ignore-groups-of-directory! :! :n
DELETE FROM groups_from_directory;
