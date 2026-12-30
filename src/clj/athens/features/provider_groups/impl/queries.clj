(ns ^:no-doc athens.features.provider-groups.impl.queries
  "The functions that HugSQL makes of `athens/features/provider_groups.sql`."
  (:require
    [hugsql.adapter.next-jdbc :as next-adapter]
    [hugsql.core              :as hugsql]
    [next.jdbc.result-set     :as result-set]))


(hugsql/def-db-fns
  "athens/features/provider_groups.sql"
  {:adapter (next-adapter/hugsql-adapter-next-jdbc
              {:builder-fn result-set/as-unqualified-kebab-maps})})
