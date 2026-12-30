-- :name people :? :*
SELECT *
FROM people_for_directory
ORDER BY created_at, user_uid;

-- :name person :? :1
SELECT *
FROM people_for_directory
WHERE user_uid = :user_uid;

-- :name person-of-external-id :? :1
SELECT *
FROM people_for_directory
WHERE external_id = :external_id;

-- :name person-of-address :? :1
SELECT *
FROM people_for_directory
WHERE email_normalized = :email_normalized;

-- :name put-person! :! :n
INSERT INTO provisioned_people (
  user_uid, external_id, user_name, user_name_normalized,
  display_name, formatted_name, given_name, family_name, said_active, updated_at
) VALUES (
  :user_uid, :external_id, :user_name, :user_name_normalized,
  :display_name, :formatted_name, :given_name, :family_name, :said_active, :now
)
ON CONFLICT (user_uid) DO UPDATE
SET external_id = excluded.external_id,
    user_name = excluded.user_name,
    user_name_normalized = excluded.user_name_normalized,
    display_name = excluded.display_name,
    formatted_name = excluded.formatted_name,
    given_name = excluded.given_name,
    family_name = excluded.family_name,
    said_active = excluded.said_active,
    updated_at = excluded.updated_at;

-- :name delete-person! :! :n
DELETE FROM provisioned_people
WHERE user_uid = :user_uid;

-- :name leave-all-groups! :! :n
DELETE FROM provisioned_group_members
WHERE user_uid = :user_uid;

-- :name groups :? :*
SELECT *
FROM provisioned_groups
ORDER BY created_at, group_uid;

-- :name group :? :1
SELECT *
FROM provisioned_groups
WHERE group_uid = :group_uid;

-- :name members :? :*
SELECT group_uid, user_uid
FROM provisioned_group_members
ORDER BY group_uid, user_uid;

-- :name members-of-group :? :*
SELECT group_uid, user_uid
FROM provisioned_group_members
WHERE group_uid = :group_uid
ORDER BY user_uid;

-- :name insert-group! :! :n
INSERT INTO provisioned_groups (group_uid, external_id, group_name, created_at, updated_at)
VALUES (:group_uid, :external_id, :group_name, :now, :now);

-- :name update-group! :! :n
UPDATE provisioned_groups
SET external_id = :external_id,
    group_name = :group_name,
    updated_at = :now
WHERE group_uid = :group_uid;

-- :name delete-group! :! :n
DELETE FROM provisioned_groups
WHERE group_uid = :group_uid;

-- :name empty-group! :! :n
DELETE FROM provisioned_group_members
WHERE group_uid = :group_uid;

-- :name insert-member! :! :n
INSERT INTO provisioned_group_members (group_uid, user_uid)
SELECT :group_uid, user_uid
FROM accounts
WHERE user_uid = :user_uid
  AND deleted_at IS NULL;
