-- Whether the directory said last that this person may use Athens. An administrator can take
-- the account away in Athens too, and a directory that says the same as before must not give
-- it back.
ALTER TABLE provisioned_people ADD COLUMN said_active INTEGER NOT NULL DEFAULT 1 CHECK (said_active IN (0, 1));

UPDATE provisioned_people
SET said_active = 0
WHERE user_uid NOT IN (SELECT user_uid FROM accounts WHERE status = 'active');

DROP VIEW people_for_directory;

CREATE VIEW people_for_directory AS
SELECT accounts.user_uid,
       accounts.email,
       accounts.email_normalized,
       accounts.display_name AS account_name,
       accounts.status,
       accounts.created_at,
       max(accounts.updated_at, coalesce(provisioned_people.updated_at, '')) AS updated_at,
       provisioned_people.user_uid IS NOT NULL AS provisioned,
       said_active,
       external_id,
       user_name,
       provisioned_people.display_name,
       formatted_name,
       given_name,
       family_name
FROM accounts
LEFT JOIN provisioned_people USING (user_uid)
WHERE deleted_at IS NULL;
