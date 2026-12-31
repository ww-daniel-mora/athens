-- :name account-count :? :1
SELECT count(*) AS account_count
FROM accounts;

-- :name account-by-uid :? :1
SELECT *
FROM current_accounts
WHERE user_uid = :user_uid;

-- :name account-by-email :? :1
SELECT *
FROM current_accounts
WHERE email_normalized = :email_normalized;

-- :name active-account-by-uid :? :1
SELECT *
FROM current_accounts
WHERE user_uid = :user_uid
  AND status = 'active';

-- :name active-account-by-oidc :? :1
SELECT *
FROM current_accounts
WHERE oidc_issuer = :oidc_issuer
  AND oidc_subject = :oidc_subject
  AND status = 'active';

-- :name insert-account! :! :n
INSERT INTO accounts (
  user_uid, email, email_normalized, display_name, role, status,
  auth_method, password_hash, oidc_issuer, oidc_subject,
  created_at, updated_at, revoked_at
) VALUES (
  :user_uid, :email, :email_normalized, :display_name, :role, 'active',
  :auth_method, :password_hash, :oidc_issuer, :oidc_subject,
  :now, :now, NULL
);

-- :name list-accounts :? :*
SELECT *
FROM current_accounts
ORDER BY email_normalized;

-- :name active-admin-count :? :1
SELECT count(*) AS admin_count
FROM accounts
WHERE status = 'active' AND role = 'admin';

-- :name update-account-role! :! :n
UPDATE accounts
SET role = :role,
    updated_at = :now
WHERE user_uid = :user_uid
  AND status = 'active';

-- :name update-account-profile! :! :n
UPDATE accounts
SET display_name = :display_name,
    updated_at = :now
WHERE user_uid = :user_uid
  AND status = 'active';

-- :name update-account-address! :! :n
UPDATE accounts
SET email = :email,
    email_normalized = :email_normalized,
    updated_at = :now
WHERE user_uid = :user_uid
  AND status = 'active'
  AND auth_method = 'oidc'
  AND email <> :email
  AND NOT EXISTS (SELECT 1
                  FROM accounts AS other
                  WHERE other.email_normalized = :email_normalized
                    AND other.user_uid <> :user_uid);

-- :name connect-account-to-oidc! :! :n
UPDATE accounts
SET auth_method = 'oidc',
    password_hash = NULL,
    oidc_issuer = :oidc_issuer,
    oidc_subject = :oidc_subject,
    updated_at = :now
WHERE user_uid = :user_uid
  AND status = 'active'
  AND (auth_method = 'password' OR oidc_issuer = :waiting);

-- :name revoke-account-row! :! :n
UPDATE accounts
SET status = 'revoked',
    revoked_at = :now,
    updated_at = :now
WHERE user_uid = :user_uid
  AND status = 'active';

-- :name restore-account-row! :! :n
UPDATE accounts
SET status = 'active',
    revoked_at = NULL,
    updated_at = :now
WHERE user_uid = :user_uid
  AND status = 'revoked'
  AND deleted_at IS NULL;

-- :name put-account-address! :! :n
UPDATE accounts
SET email = :email,
    email_normalized = :email_normalized,
    updated_at = :now
WHERE user_uid = :user_uid
  AND deleted_at IS NULL
  AND email <> :email;

-- An address has no space in it, so nobody can ask for the one that is left.
-- :name delete-account-row! :! :n
UPDATE accounts
SET email_normalized = email_normalized || ' ' || user_uid,
    oidc_issuer = CASE auth_method WHEN 'oidc' THEN :waiting END,
    oidc_subject = CASE auth_method WHEN 'oidc' THEN user_uid END,
    deleted_at = :now,
    updated_at = :now
WHERE user_uid = :user_uid
  AND status = 'revoked'
  AND deleted_at IS NULL;

-- :name photo-ids :? :*
SELECT user_uid, photo_id
FROM account_photos;

-- :name photo :? :1
SELECT jpeg
FROM account_photos
WHERE user_uid = :user_uid
  AND photo_id = :photo_id;

-- :name put-photo! :! :n
INSERT INTO account_photos (user_uid, photo_id, jpeg)
VALUES (:user_uid, :photo_id, :jpeg)
ON CONFLICT (user_uid) DO UPDATE
SET photo_id = excluded.photo_id,
    jpeg = excluded.jpeg;

-- :name delete-photo! :! :n
DELETE FROM account_photos
WHERE user_uid = :user_uid;
