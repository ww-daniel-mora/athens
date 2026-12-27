-- What a token may do with the graph. 'write' includes 'read'. No token may do
-- anything with accounts, so one from before this keeps the graph and loses the rest.
ALTER TABLE api_tokens
    ADD COLUMN access TEXT NOT NULL DEFAULT 'write' CHECK (access IN ('read', 'write'));
