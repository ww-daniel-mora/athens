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

-- :name providers :? :*
SELECT id, service, name, address, model, key
FROM server_setup_providers
ORDER BY rowid;

-- :name provider :? :1
SELECT id, service, name, address, model, key
FROM server_setup_providers
WHERE id = :id;

-- :name insert-provider! :! :n
INSERT INTO server_setup_providers (id, service, name, address, model, key)
VALUES (:id, :service, :name, :address, :model, :key);

-- :name update-provider! :! :n
UPDATE server_setup_providers
SET address = :address, model = :model, key = :key
WHERE id = :id;

-- :name delete-provider! :! :n
DELETE FROM server_setup_providers
WHERE id = :id;
