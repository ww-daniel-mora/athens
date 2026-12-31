-- :name setup-changes :? :*
SELECT service, setting, value
FROM server_setup_changes;

-- :name put-setup-change! :! :n
INSERT INTO server_setup_changes (service, setting, value)
VALUES (:service, :setting, :value)
ON CONFLICT (service, setting) DO UPDATE SET value = excluded.value;

-- :name delete-setup-change! :! :n
DELETE FROM server_setup_changes
WHERE service = :service AND setting = :setting;
