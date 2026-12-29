(ns ^:no-doc athens.features.api-tokens.impl.queries
  "The functions that HugSQL makes of `athens/features/api_tokens.sql`."
  (:require
    [hugsql.adapter.next-jdbc :as next-adapter]
    [hugsql.core              :as hugsql]
    [next.jdbc.result-set     :as result-set]))


(hugsql/def-db-fns
  "athens/features/api_tokens.sql"
  {:adapter (next-adapter/hugsql-adapter-next-jdbc
              {:builder-fn result-set/as-unqualified-kebab-maps})})
