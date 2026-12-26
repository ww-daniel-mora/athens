(ns athens.self-hosted.op-log
  "The ordered record of every change to a graph: one Fluree ledger per graph.

  An entry is an event as the server accepted it, under a sequence number that
  only grows. Nothing here changes or removes an entry. What the event changed in
  the graph is written with it, in one Fluree transaction, so the ledger holds the
  graph too, as it is and as it was (`athens.self-hosted.triples`).

  One server writes the log. The `position` is the last entry that its own graph
  has, which can be behind the log. An event is only added right after it.

  Never holds accounts, credentials or roles, which live in the SecureStore."
  (:require
    [athens.self-hosted.fluree :as fluree]
    [clojure.edn               :as edn]
    [clojure.string            :as string])
  (:import
    (java.util
      UUID)))


(def ^:private page-size 500)


(defn- op-iri
  [id]
  (str "<urn:uuid:" (UUID/fromString (str id)) ">"))


(defn- query
  [log & sparql]
  (fluree/select log (apply str sparql)))


(defn seq-of
  "Sequence number of the event with id, or nil."
  [log id]
  (:seq (first (query log "SELECT ?seq { " (op-iri id) " <urn:athens:op/seq> ?seq }"))))


(defn last-seq
  "Sequence number of the newest entry, or 0 when there is none."
  [log]
  (:seq (first (query log "SELECT ?seq { <urn:athens:log> <urn:athens:log/seq> ?seq }"))))


(defn open!
  "Opens the log in the ledger of `config`, see `fluree/connect!`. A new ledger
  gets an empty log. The position is before the first entry."
  [config]
  (let [log (fluree/connect! config)]
    (fluree/update! log (str "INSERT { <urn:athens:log> <urn:athens:log/id> " (fluree/literal (str (random-uuid))) " ;
                                                         <urn:athens:log/seq> 0 }
                              WHERE { FILTER NOT EXISTS { <urn:athens:log> <urn:athens:log/id> ?id } }"))
    (assoc log
           :id       (:id (first (query log "SELECT ?id { <urn:athens:log> <urn:athens:log/id> ?id }")))
           :position (atom 0))))


(defn id
  "Which log this is."
  [log]
  (:id log))


(defn position
  "The last entry that this server's graph has."
  [log]
  @(:position log))


(defn append!
  "Records event under id, with its `changes` in the graph (`triples/changes`),
  and moves the position to it. Returns its sequence number.

  Throws `:op-log/conflict` when the log has gone on past the position, or has id
  already. After any other error the entry may or may not be there."
  [log ^UUID id event {:keys [removed added]}]
  (let [here (position log)
        next (inc here)
        op   (op-iri id)]
    (fluree/update! log
                    (str "DELETE { <urn:athens:log> <urn:athens:log/seq> " here " .\n" (string/join " .\n" removed) " }\n"
                         "INSERT { <urn:athens:log> <urn:athens:log/seq> " next " .\n"
                         op " <urn:athens:op/seq> " next " ; <urn:athens:op/edn> " (fluree/literal (pr-str event)) " .\n"
                         (string/join " .\n" added) " }\n"
                         "WHERE { <urn:athens:log> <urn:athens:log/seq> " here " .
                                  FILTER NOT EXISTS { " op " <urn:athens:op/seq> ?seq } }"))
    ;; Fluree answers the same when nothing matched.
    (when-not (= next (seq-of log id))
      (throw (ex-info "The log has gone on, or has this event already" {:type :op-log/conflict})))
    (reset! (:position log) next)))


(defn- page
  [log since]
  (query log "SELECT ?id ?seq ?data { ?id <urn:athens:op/seq> ?seq ; <urn:athens:op/edn> ?data FILTER(?seq > " since ") }
              ORDER BY ?seq LIMIT " page-size))


(defn entries
  "The {:seq :id :event} after sequence number since, oldest first. Reducible,
  not a seq: entries are read as they are used, so a long log is never in memory."
  [log since]
  (eduction cat
            (map (fn [{:keys [seq id data]}]
                   {:seq   seq
                    :id    (UUID/fromString (subs (str id) (count "urn:uuid:")))
                    :event (edn/read-string data)}))
            (iteration #(page log %)
                       :initk since
                       :somef not-empty
                       :kf    #(when (= page-size (count %)) (:seq (peek %))))))


(defn follow!
  "Calls `f` with each entry after the position, or after `since`, and moves the
  position along. `f` brings the graph up to date with the entry."
  ([log f]
   (follow! log (position log) f))
  ([log since f]
   (reset! (:position log) since)
   (run! (fn [entry]
           (f entry)
           (reset! (:position log) (:seq entry)))
         (entries log since))))
