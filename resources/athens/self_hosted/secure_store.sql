-- :name account-count :? :1
SELECT count(*) AS account_count
FROM accounts;

-- :name account-by-uid :? :1
SELECT *
FROM accounts
WHERE user_uid = :user_uid;

-- :name account-by-email :? :1
SELECT *
FROM accounts
WHERE email_normalized = :email_normalized;

-- :name account-by-oidc :? :1
SELECT *
FROM accounts
WHERE oidc_issuer = :oidc_issuer
  AND oidc_subject = :oidc_subject;

-- :name active-account-by-uid :? :1
SELECT *
FROM accounts
WHERE user_uid = :user_uid
  AND status = 'active';

-- :name active-account-by-oidc :? :1
SELECT *
FROM accounts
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
FROM accounts
ORDER BY email_normalized;

-- :name people-of-graph :? :*
SELECT user_uid, display_name
FROM accounts JOIN graph_members USING (user_uid)
WHERE graph_uid = :graph_uid
  AND status = 'active'
ORDER BY display_name, user_uid;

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

-- :name revoke-account-tokens! :! :n
UPDATE api_tokens
SET revoked_at = :now
WHERE user_uid = :user_uid
  AND revoked_at IS NULL;

-- :name insert-invite! :! :n
INSERT INTO invites (
  invite_uid, reserved_user_uid, token_hash, kind,
  email, email_normalized, role, inviter_user_uid,
  created_at, expires_at, consumed_at, revoked_at,
  email_delivery_status, email_delivery_attempts,
  email_delivered_at, email_failed_at, email_last_error_code
) VALUES (
  :invite_uid, :reserved_user_uid, :token_hash, :kind,
  :email, :email_normalized, :role, :inviter_user_uid,
  :created_at, :expires_at, NULL, NULL,
  :email_delivery_status, 0, NULL, NULL, NULL
);

-- :name invite-by-uid :? :1
SELECT *
FROM invites
WHERE invite_uid = :invite_uid;

-- :name list-invites :? :*
SELECT *
FROM invites
ORDER BY created_at DESC;

-- :name claim-invite! :? :1
UPDATE invites
SET consumed_at = :now
WHERE token_hash = :token_hash
  AND consumed_at IS NULL
  AND revoked_at IS NULL
  AND expires_at > :now
RETURNING *;

-- :name revoke-invite-row! :! :n
UPDATE invites
SET revoked_at = :now
WHERE invite_uid = :invite_uid
  AND consumed_at IS NULL
  AND revoked_at IS NULL;

-- :name mark-invite-sent! :! :n
UPDATE invites
SET email_delivery_status = 'sent',
    email_delivery_attempts = :attempts,
    email_delivered_at = :now,
    email_failed_at = NULL,
    email_last_error_code = NULL
WHERE invite_uid = :invite_uid
  AND kind = 'email'
  AND email_delivery_status = 'pending'
  AND consumed_at IS NULL
  AND revoked_at IS NULL;

-- :name mark-invite-failed-and-revoke! :! :n
UPDATE invites
SET email_delivery_status = 'failed',
    email_delivery_attempts = :attempts,
    email_failed_at = :now,
    email_delivered_at = NULL,
    email_last_error_code = :error_code,
    revoked_at = :now
WHERE invite_uid = :invite_uid
  AND kind = 'email'
  AND email_delivery_status = 'pending'
  AND consumed_at IS NULL
  AND revoked_at IS NULL;

-- :name insert-api-token! :! :n
INSERT INTO api_tokens (
  token_uid, token_hash, user_uid, display_prefix, display_name, access,
  created_at, revoked_at
) VALUES (
  :token_uid, :token_hash, :user_uid, :display_prefix, :display_name, :access,
  :now, NULL
);

-- :name active-api-token-account :? :1
SELECT a.*, t.access
FROM api_tokens t
JOIN accounts a ON a.user_uid = t.user_uid
WHERE t.token_hash = :token_hash
  AND t.revoked_at IS NULL
  AND a.status = 'active';

-- :name own-api-tokens :? :*
SELECT token_uid, display_prefix, display_name, access, created_at, revoked_at
FROM api_tokens
WHERE user_uid = :user_uid
ORDER BY created_at DESC;

-- :name revoke-own-api-token! :! :n
UPDATE api_tokens
SET revoked_at = :now
WHERE token_uid = :token_uid
  AND user_uid = :user_uid
  AND revoked_at IS NULL;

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

-- :name insert-graph! :! :n
INSERT INTO graphs (graph_uid, name, color, ledger, created_at)
VALUES (:graph_uid, :name, :color, :ledger, :now);

-- :name insert-graph-member! :! :n
INSERT INTO graph_members (graph_uid, user_uid, role, added_at)
VALUES (:graph_uid, :user_uid, :role, :now);

-- :name graph-of-member :? :1
SELECT graphs.*, graph_members.role
FROM graphs
JOIN graph_members USING (graph_uid)
JOIN accounts USING (user_uid)
WHERE graph_uid = :graph_uid
  AND user_uid = :user_uid
  AND status = 'active';

-- :name graphs-of-member :? :*
SELECT graphs.*, graph_members.role
FROM graphs
JOIN graph_members USING (graph_uid)
WHERE user_uid = :user_uid
ORDER BY graphs.created_at, graph_uid;

-- :name update-graph! :! :n
UPDATE graphs
SET name = :name,
    color = :color
WHERE graph_uid = :graph_uid;
