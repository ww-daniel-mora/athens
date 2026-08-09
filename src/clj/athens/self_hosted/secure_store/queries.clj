(ns athens.self-hosted.secure-store.queries
  "Private HugSQL boundary. Domain code in athens.self-hosted.secure-store is
  the only namespace that should call these generated functions."
  (:require
    [hugsql.adapter.next-jdbc :as next-adapter]
    [hugsql.core              :as hugsql]
    [next.jdbc.result-set     :as result-set]))


(hugsql/def-db-fns
  "athens/self_hosted/secure_store.sql"
  {:adapter (next-adapter/hugsql-adapter-next-jdbc
              {:builder-fn result-set/as-unqualified-kebab-maps})})
