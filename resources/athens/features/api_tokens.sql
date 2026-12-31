-- :name insert-api-token! :! :n
INSERT INTO api_tokens (
  token_uid, token_hash, user_uid, display_prefix, display_name, access,
  created_at, revoked_at
) VALUES (
  :token_uid, :token_hash, :user_uid, :display_prefix, :display_name, :access,
  :now, NULL
);

-- :name working-api-token :? :1
SELECT user_uid, access, last_used_at
FROM api_tokens
WHERE token_hash = :token_hash
  AND revoked_at IS NULL;

-- :name own-api-tokens :? :*
SELECT token_uid, display_prefix, display_name, access, created_at, revoked_at, last_used_at
FROM api_tokens
WHERE user_uid = :user_uid
ORDER BY created_at DESC;

-- :name use-api-token! :! :n
UPDATE api_tokens
SET last_used_at = :now
WHERE token_hash = :token_hash;

-- :name revoke-own-api-token! :! :n
UPDATE api_tokens
SET revoked_at = :now
WHERE token_uid = :token_uid
  AND user_uid = :user_uid
  AND revoked_at IS NULL;

-- :name revoke-account-tokens! :! :n
UPDATE api_tokens
SET revoked_at = :now
WHERE user_uid = :user_uid
  AND revoked_at IS NULL;
