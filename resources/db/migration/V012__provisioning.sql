-- What a directory says with SCIM about the people and the groups of this installation.

-- When a directory deleted the account. Its row stays, as graphs name its writing by it. Its
-- address and its identity are free again.
ALTER TABLE accounts ADD COLUMN deleted_at TEXT;

-- What the directory calls someone. The address and the name that count are in accounts.
CREATE TABLE provisioned_people (
    user_uid              TEXT PRIMARY KEY NOT NULL REFERENCES accounts(user_uid),
    external_id           TEXT,
    user_name             TEXT NOT NULL,
    user_name_normalized  TEXT NOT NULL UNIQUE,
    display_name          TEXT,
    formatted_name        TEXT,
    given_name            TEXT,
    family_name           TEXT,
    updated_at            TEXT NOT NULL
);

CREATE UNIQUE INDEX provisioned_people_external_id_unique
    ON provisioned_people (external_id)
    WHERE external_id IS NOT NULL;

CREATE TABLE provisioned_groups (
    group_uid    TEXT PRIMARY KEY NOT NULL,
    external_id  TEXT,
    group_name   TEXT NOT NULL UNIQUE,
    created_at   TEXT NOT NULL,
    updated_at   TEXT NOT NULL
);

CREATE TABLE provisioned_group_members (
    group_uid  TEXT NOT NULL REFERENCES provisioned_groups(group_uid) ON DELETE CASCADE,
    user_uid   TEXT NOT NULL REFERENCES accounts(user_uid),
    PRIMARY KEY (group_uid, user_uid)
);

CREATE INDEX provisioned_group_members_user_idx ON provisioned_group_members (user_uid);

-- Everyone as the directory sees them, also those it never said anything about.
CREATE VIEW people_for_directory AS
SELECT accounts.user_uid,
       accounts.email,
       accounts.email_normalized,
       accounts.display_name AS account_name,
       accounts.status,
       accounts.created_at,
       max(accounts.updated_at, coalesce(provisioned_people.updated_at, '')) AS updated_at,
       provisioned_people.user_uid IS NOT NULL AS provisioned,
       external_id,
       user_name,
       provisioned_people.display_name,
       formatted_name,
       given_name,
       family_name
FROM accounts
LEFT JOIN provisioned_people USING (user_uid)
WHERE deleted_at IS NULL;

-- One row when the groups of the directory count, from the configuration. Those that the
-- provider of single sign-on named do not count then.
CREATE TABLE groups_from_directory (
    id  INTEGER PRIMARY KEY CHECK (id = 1)
);

DROP VIEW current_account_groups;

CREATE VIEW current_account_groups AS
SELECT user_uid, group_name
FROM account_groups
WHERE expires_at > strftime('%Y-%m-%dT%H:%M:%fZ', 'now')
  AND NOT EXISTS (SELECT 1 FROM groups_from_directory)
UNION ALL
SELECT user_uid, group_name
FROM provisioned_group_members
JOIN provisioned_groups USING (group_uid)
WHERE EXISTS (SELECT 1 FROM groups_from_directory);
