-- When a token last worked. Null for one that has not.
ALTER TABLE api_tokens ADD COLUMN last_used_at TEXT;

-- The agents that the single sign-on provider let in for someone. `client` is what the
-- provider calls the agent, and `name` what the agent calls itself.
CREATE TABLE connected_agents (
    user_uid     TEXT NOT NULL REFERENCES accounts(user_uid),
    client       TEXT NOT NULL,
    name         TEXT,
    access       TEXT NOT NULL CHECK (access IN ('read', 'write')),
    last_used_at TEXT NOT NULL,
    PRIMARY KEY (user_uid, client)
);
