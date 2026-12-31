-- The providers of a service that an administrator added. Which one is in use is the setting
-- `provider` of the service in server_setup_changes. Without it, that is the one of the
-- configuration.
CREATE TABLE server_setup_providers (
    id      TEXT PRIMARY KEY NOT NULL,
    service TEXT NOT NULL,
    name    TEXT NOT NULL,
    address TEXT NOT NULL,
    model   TEXT NOT NULL,
    key     TEXT
);
