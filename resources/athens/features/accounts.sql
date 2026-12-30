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
  AND auth_method = 'password';

-- :name revoke-account-row! :! :n
UPDATE accounts
SET status = 'revoked',
    revoked_at = :now,
    updated_at = :now
WHERE user_uid = :user_uid
  AND status = 'active';
