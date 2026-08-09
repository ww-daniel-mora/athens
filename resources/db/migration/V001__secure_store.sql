CREATE TABLE accounts (
    user_uid          TEXT PRIMARY KEY NOT NULL,
    email             TEXT NOT NULL,
    email_normalized  TEXT NOT NULL UNIQUE,
    display_name      TEXT NOT NULL CHECK (length(trim(display_name)) > 0),
    role              TEXT NOT NULL CHECK (role IN ('admin', 'member')),
    status            TEXT NOT NULL CHECK (status IN ('active', 'revoked')),
    auth_method       TEXT NOT NULL CHECK (auth_method IN ('password', 'oidc')),
    password_hash     TEXT,
    oidc_issuer       TEXT,
    oidc_subject      TEXT,
    created_at        TEXT NOT NULL,
    updated_at        TEXT NOT NULL,
    revoked_at        TEXT,
    CHECK (
      (auth_method = 'password'
       AND password_hash IS NOT NULL
       AND oidc_issuer IS NULL
       AND oidc_subject IS NULL)
      OR
      (auth_method = 'oidc'
       AND password_hash IS NULL
       AND oidc_issuer IS NOT NULL
       AND oidc_subject IS NOT NULL)
    ),
    CHECK (
      (status = 'active' AND revoked_at IS NULL)
      OR
      (status = 'revoked' AND revoked_at IS NOT NULL)
    )
);

CREATE UNIQUE INDEX accounts_oidc_identity_unique
    ON accounts (oidc_issuer, oidc_subject)
    WHERE oidc_issuer IS NOT NULL AND oidc_subject IS NOT NULL;

CREATE TABLE invites (
    invite_uid                 TEXT PRIMARY KEY NOT NULL,
    reserved_user_uid          TEXT NOT NULL UNIQUE,
    token_hash                 TEXT NOT NULL UNIQUE,
    kind                       TEXT NOT NULL CHECK (kind IN ('link', 'email')),
    email                      TEXT,
    email_normalized           TEXT,
    role                       TEXT NOT NULL CHECK (role IN ('admin', 'member')),
    inviter_user_uid           TEXT NOT NULL REFERENCES accounts(user_uid),
    created_at                 TEXT NOT NULL,
    expires_at                 TEXT NOT NULL,
    consumed_at                TEXT,
    revoked_at                 TEXT,
    email_delivery_status      TEXT CHECK (email_delivery_status IN ('pending', 'sent', 'failed')),
    email_delivery_attempts    INTEGER NOT NULL DEFAULT 0 CHECK (email_delivery_attempts >= 0),
    email_delivered_at         TEXT,
    email_failed_at            TEXT,
    email_last_error_code      TEXT,
    CHECK (expires_at > created_at),
    CHECK (consumed_at IS NULL OR revoked_at IS NULL),
    CHECK (
      (kind = 'link'
       AND email IS NULL
       AND email_normalized IS NULL
       AND email_delivery_status IS NULL
       AND email_delivery_attempts = 0
       AND email_delivered_at IS NULL
       AND email_failed_at IS NULL
       AND email_last_error_code IS NULL)
      OR
      (kind = 'email'
       AND email IS NOT NULL
       AND email_normalized IS NOT NULL
       AND email_delivery_status IS NOT NULL)
    ),
    CHECK (
      kind = 'link'
      OR (email_delivery_status = 'pending'
          AND email_delivered_at IS NULL
          AND email_failed_at IS NULL)
      OR (email_delivery_status = 'sent'
          AND email_delivered_at IS NOT NULL
          AND email_failed_at IS NULL
          AND email_last_error_code IS NULL)
      OR (email_delivery_status = 'failed'
          AND email_delivered_at IS NULL
          AND email_failed_at IS NOT NULL
          AND email_last_error_code IS NOT NULL
          AND revoked_at IS NOT NULL)
    )
);

CREATE UNIQUE INDEX invites_pending_email_unique
    ON invites (email_normalized)
    WHERE kind = 'email' AND consumed_at IS NULL AND revoked_at IS NULL;

CREATE INDEX invites_inviter_idx ON invites (inviter_user_uid);

CREATE TABLE api_tokens (
    token_uid       TEXT PRIMARY KEY NOT NULL,
    token_hash      TEXT NOT NULL UNIQUE,
    user_uid        TEXT NOT NULL REFERENCES accounts(user_uid),
    display_prefix  TEXT NOT NULL,
    display_name    TEXT,
    created_at      TEXT NOT NULL,
    revoked_at      TEXT
);

CREATE INDEX api_tokens_user_idx ON api_tokens (user_uid);
