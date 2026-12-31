-- What an administrator changed in how the server is set up. It wins over the configuration,
-- and a setting that has no row here is as the configuration says. `value` is JSON.
CREATE TABLE server_setup_changes (
    service TEXT NOT NULL,
    setting TEXT NOT NULL,
    value   TEXT NOT NULL,
    PRIMARY KEY (service, setting)
);
