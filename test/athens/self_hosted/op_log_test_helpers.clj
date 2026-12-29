(ns athens.self-hosted.op-log-test-helpers
  "The tests need a Fluree server, at FLUREE_URL. `fluree server run --memory`
  is enough."
  (:require
    [athens.common-events.graph.atomic :as atomic-graph-ops]
    [athens.common-events.graph.ops    :as graph-ops]
    [athens.features.graph-access.core :as graph-access]
    [athens.self-hosted.op-log         :as op-log]
    [datascript.core                   :as d]))


(defn new-ledger
  "The configuration of a ledger that is not there yet."
  []
  {:url    (or (System/getenv "FLUREE_URL") "http://localhost:8090")
   :ledger (str "test-" (random-uuid))})


(defn new-op-log
  "Stands in for the OpLog component: an empty log, of the first graph or another."
  ([]
   (new-op-log graph-access/first-graph))
  ([graph]
   {:connection (assoc (op-log/create! (new-ledger) (constantly nil)) :graph graph)}))


(defn events
  "Every event in the log, oldest first."
  [{:keys [connection]}]
  (into [] (map :event) (op-log/entries connection 0)))


(defn random-op
  "An edit of a small outline, so that edits often meet. Some do not apply."
  [^java.util.Random random db]
  (let [pick  #(nth % (.nextInt random (count %)))
        uids  (into ["none"] (d/q '[:find [?u ...] :where [?b :block/uid ?u] [?b :block/string]] db))
        pages (into ["Page"] (d/q '[:find [?t ...] :where [_ :node/title ?t]] db))
        place (fn []
                (if (.nextBoolean random)
                  {:page/title (pick pages) :relation (pick [:first :last])}
                  {:block/uid (pick uids) :relation (pick [:first :last :before :after {:page/title "key"}])}))]
    (case (.nextInt random 11)
      (0 1) (atomic-graph-ops/make-block-new-op (str (java.util.UUID. (.nextLong random) (.nextLong random))) (place))
      (2 3) (graph-ops/build-block-save-op db (pick uids) (pick ["plain" "[[Page]] and [[Other]]" "#tag ((none))" (str "see ((" (pick uids) "))") "\"q\" \\ \n \ud83c\udfb2" "don\\u0027t \\u0022" ""]))
      4     (atomic-graph-ops/make-block-move-op (pick uids) (place))
      5     (atomic-graph-ops/make-block-remove-op (pick uids))
      6     (atomic-graph-ops/make-block-open-op (pick uids) (.nextBoolean random))
      7     (atomic-graph-ops/make-page-rename-op (pick pages) (pick ["Page" "Other" "Third"]))
      8     (atomic-graph-ops/make-shortcut-new-op (pick pages))
      9     (atomic-graph-ops/make-shortcut-move-op (pick ["Page" "Gone"]) {:page/title (pick pages) :relation (pick [:before :after])})
      10    (atomic-graph-ops/make-shortcut-remove-op (pick pages)))))
