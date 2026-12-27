-- What a token may do with the graph. 'write' includes 'read'.
ALTER TABLE api_tokens
    ADD COLUMN access TEXT NOT NULL DEFAULT 'write' CHECK (access IN ('read', 'write'));
