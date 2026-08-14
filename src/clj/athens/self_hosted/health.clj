(ns athens.self-hosted.health
  "Cheap, read-only liveness checks shared by /health-check
  (components/web.clj) and the admin-only instance-status endpoint
  (web/api_v1/admin.clj) - a leaf namespace with no dependency on either,
  so both can require it without a circular require (components/web.clj
  already requires web/api_v1, so that direction can't run the other
  way)."
  (:require
    [athens.common.logging           :as log]
    [athens.self-hosted.secure-store :as secure-store-domain]
    [datascript.core                 :as d]))


(defn check
  "DataScript is checked via a trivial query (proves the conn is
  actually queryable, not just non-nil); Fluree is checked by confirming
  its connection was established at startup - skipped entirely in
  :in-memory? mode, where there's no Fluree connection at all by
  design."
  [datascript fluree config secure-store]
  (let [in-memory? (-> config :config :in-memory?)
        ds-ok? (try
                (some? (d/q '[:find ?e :where [?e :block/uid _]] @(:conn datascript)))
                (catch Exception ex
                  (log/error ex "health-check: DataScript query failed")
                  false))
        fl-ok? (or in-memory? (some? @(:conn-atom fluree)))]
    {:datascript   ds-ok?
     :fluree       fl-ok?
     :secure-store (secure-store-domain/healthy? secure-store)}))
