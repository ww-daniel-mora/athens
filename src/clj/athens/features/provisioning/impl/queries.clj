(ns ^:no-doc athens.features.provisioning.impl.queries
  "The functions that HugSQL makes of `athens/features/provisioning.sql`."
  (:require
    [hugsql.adapter.next-jdbc :as next-adapter]
    [hugsql.core              :as hugsql]
    [next.jdbc.result-set     :as result-set]))


(hugsql/def-db-fns
  "athens/features/provisioning.sql"
  {:adapter (next-adapter/hugsql-adapter-next-jdbc
              {:builder-fn result-set/as-unqualified-kebab-maps})})
