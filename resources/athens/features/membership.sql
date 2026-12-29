-- :name insert-invite! :! :n
INSERT INTO invites (
  invite_uid, reserved_user_uid, token_hash, kind,
  email, email_normalized, role, graph_uid, inviter_user_uid,
  created_at, expires_at, consumed_at, revoked_at,
  email_delivery_status, email_delivery_attempts,
  email_delivered_at, email_failed_at, email_last_error_code
) VALUES (
  :invite_uid, :reserved_user_uid, :token_hash, :kind,
  :email, :email_normalized, :role, :graph_uid, :inviter_user_uid,
  :created_at, :expires_at, NULL, NULL,
  :email_delivery_status, 0, NULL, NULL, NULL
);

-- :name invite-by-uid :? :1
SELECT invites.*, graphs.name AS graph_name
FROM invites
JOIN graphs USING (graph_uid)
WHERE invite_uid = :invite_uid;

-- :name list-invites :? :*
SELECT invites.*, graphs.name AS graph_name
FROM invites
JOIN graphs USING (graph_uid)
ORDER BY invites.created_at DESC;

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

-- :name revoke-invites-to-graph! :! :n
UPDATE invites
SET revoked_at = :now
WHERE graph_uid = :graph_uid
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
