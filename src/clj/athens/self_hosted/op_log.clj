(ns athens.self-hosted.op-log
  "The ordered record of every change to a graph: one Fluree ledger per graph.

  An entry is an event as the server accepted it, under a sequence number that
  only grows. No entry of a finished log is changed or removed. What the event
  changed in the graph is written with it, in one Fluree transaction, so the ledger
  holds the graph too, as it is and as it was (`athens.self-hosted.triples`).

  One server writes the log. The `position` is the last entry that its own graph
  has, which can be behind the log. An event is only added right after it.

  Never holds accounts, credentials or roles, which live in the SecureStore."
  (:require
    [athens.self-hosted.fluree :as fluree]
    [athens.self-hosted.triples :as triples]
    [clojure.edn               :as edn]
    [clojure.string            :as string])
  (:import
    (java.util
      UUID)))


(def ^:private batch-size 500)


(def ^:private ledger-format
  "Goes up when the same event is written as other triples than before, or changes the
  graph in another way. 2: a text for the order of a block."
  2)


(defn- op-iri
  [id]
  (str "<urn:uuid:" (UUID/fromString (str id)) ">"))


(defn- query
  [log & sparql]
  (fluree/select log (apply str sparql)))


(defn seq-of
  "Sequence number of the event with id, or nil."
  [log id]
  (:seq (first (query log "SELECT ?seq { " (op-iri id) " <urn:athens-log:seq> ?seq }"))))


(defn look-up
  "What a new event has to know: `:last`, the newest entry, and `:seq`, the entry
  that the event with id is already, if any.

  Throws `:fluree/unanswered` when Fluree has another log, or not all that the graph
  has, as after an older copy was put back: it cannot answer for this one."
  [log event-id]
  ;; Asked first: while Fluree answers, the position can move on.
  (let [here  @(:position log)
        found (first (query log "SELECT ?log ?last ?seq { <urn:athens-log:log> <urn:athens-log:id> ?log ;
                                                                               <urn:athens-log:last> ?last
                                                          OPTIONAL { " (op-iri event-id) " <urn:athens-log:seq> ?seq } }"))]
    (when-not (and (= (:id log) (:log found))
                   (<= here (:last found)))
      (throw (ex-info "Fluree does not have the log that this graph was made from" {:type :fluree/unanswered})))
    found))


(defn last-seq
  "Sequence number of the newest entry, 0 before the first. Throws like `look-up`."
  [log]
  (:last (look-up log (UUID. 0 0))))


(defn open
  "The log in the ledger of `config` (see `fluree/connect`), or nil when there is
  none. The position is before the first entry. The events of each format can be read,
  but see `check-format` before anything else is done with it."
  [config]
  (let [connection (fluree/connect config)]
    (when-some [{:keys [id written]} (when (fluree/ledger? connection)
                                       (first (query connection "SELECT ?id ?written { <urn:athens-log:log> <urn:athens-log:id> ?id
                                                                                       OPTIONAL { <urn:athens-log:log> <urn:athens-log:format> ?written } }")))]
      (assoc connection :id id :format (or written 1) :position (atom 0) :writer (Object.)))))


(defn check-format
  "The log, or an exception when another version of Athens wrote its ledger in a way
  that this one cannot go on with."
  [{:keys [ledger] written :format :as log}]
  (when-not (= ledger-format written)
    (throw (ex-info (str "The ledger " ledger " has format " written ", and this version of Athens needs format " ledger-format
                         ". Copy the graph into a new ledger with athens-cli save and load. See Upgrade in helm/athens/README.md")
                    {:type :op-log/format})))
  log)


(defn- unfinished
  "How many entries a log has that was not filled to the end, or nil."
  [connection]
  (when (fluree/ledger? connection)
    (:last (first (query connection "SELECT ?last { <urn:athens-log:log> <urn:athens-log:last> ?last
                                                    FILTER NOT EXISTS { <urn:athens-log:log> <urn:athens-log:id> ?id } }")))))


(defn create!
  "Makes a log in the ledger of `config`, and the ledger. `(fill! log)` adds its
  first entries. Until that has returned there is nothing to `open`. Refuses a
  ledger that has a log, or entries that someone else is adding or left there."
  [config fill!]
  (let [log (assoc (fluree/connect config) :id (str (random-uuid)) :format ledger-format :position (atom 0) :writer (Object.))]
    (when (open config)
      (throw (ex-info (str "The ledger " (:ledger config) " has a graph already") {:type :op-log/exists})))
    (when (pos? (or (unfinished log) 0))
      (throw (ex-info (str "The ledger " (:ledger config) " has an import that is not finished. Run athens-cli load again")
                      {:type :op-log/unfinished})))
    (fluree/create-ledger! log)
    (fluree/update! log "INSERT { <urn:athens-log:log> <urn:athens-log:last> 0 }
                         WHERE { FILTER NOT EXISTS { <urn:athens-log:log> <urn:athens-log:last> ?last } }")
    (fluree/update! log (str "INSERT DATA { " (string/join " .\n" (triples/lasting "<urn:athens-log:log>")) " }"))
    (fill! log)
    (fluree/update! log (str "INSERT DATA { <urn:athens-log:log> <urn:athens-log:id> " (fluree/literal (:id log))
                             " ; <urn:athens-log:format> " ledger-format " }"))
    log))


(defn drop-unfinished!
  "Deletes the ledger of `config` if it has a log that was not filled to the end."
  [config]
  (let [connection (fluree/connect config)]
    (when (unfinished connection)
      (fluree/drop-ledger! connection))))


(defn id
  "Which log this is."
  [log]
  (:id log))


(defn position
  "The last entry that this server's graph has. `append!` and `follow!` move it, and
  their callers change the graph with them."
  [log]
  @(:position log))


(defn alone
  "Calls `f` while nobody else is in here for this log. That is for logging, applying and
  broadcasting an event, and for a client that joins, so that everyone sees one order of
  events."
  [{:keys [writer]} f]
  (locking writer
    (f)))


(defn- written
  "The event as text. Refuses one that would not come back as it was, such as one
  with a keyword that has a space: a log that cannot be read is lost."
  [event]
  (let [data (pr-str event)]
    (when-not (= event (try (edn/read-string data) (catch RuntimeException _ nil)))
      (throw (ex-info "This change cannot be written down" {:type :op-log/unreadable})))
    data))


(defn append!
  "Records event under id, with its `changes` in the graph and the pages that they
  are about (`triples/changes`), and moves the position to it: the caller now brings its graph there. Returns
  its sequence number.

  Throws `:op-log/conflict` when the log has gone on past the position, or has id
  already. After `:fluree/unanswered` the entry may or may not be there."
  [log ^UUID id event {:keys [removed added pages]}]
  (let [here (position log)
        next (inc here)
        op   (op-iri id)
        data (written event)]
    (fluree/update! log
                    (str "DELETE { <urn:athens-log:log> <urn:athens-log:last> " here " .\n" (string/join " .\n" removed) " }\n"
                         "INSERT { <urn:athens-log:log> <urn:athens-log:last> " next " .\n"
                         op " <urn:athens-log:seq> " next " ; <urn:athens-log:edn> " (fluree/literal data) " .\n"
                         (string/join (map #(str op " <urn:athens-log:page> " % " .\n") pages))
                         (string/join " .\n" added) " }\n"
                         "WHERE { <urn:athens-log:log> <urn:athens-log:last> " here " .
                                  FILTER NOT EXISTS { " op " <urn:athens-log:seq> ?seq } }"))
    ;; Fluree answers the same when nothing matched.
    (when-not (= next (seq-of log id))
      (throw (ex-info "The log has gone on, or has this event already" {:type :op-log/conflict})))
    (reset! (:position log) next)))


(defn- batch
  [log since]
  (query log "SELECT ?id ?seq ?data { ?id <urn:athens-log:seq> ?seq ; <urn:athens-log:edn> ?data FILTER(?seq > " since ") }
              ORDER BY ?seq LIMIT " batch-size))


(defn- entry
  [{:keys [seq id data]}]
  {:seq   seq
   :id    (UUID/fromString (subs (str id) (count "urn:uuid:")))
   :event (edn/read-string data)})


(defn entries
  "The {:seq :id :event} after sequence number since, oldest first. Reducible,
  not a seq: entries are read as they are used, so a long log is never in memory."
  [log since]
  (eduction cat
            (map entry)
            (iteration #(batch log %)
                       :initk since
                       :somef not-empty
                       :kf    #(when (= batch-size (count %)) (:seq (peek %))))))


(defn entries-about
  "The last `limit` entries, newest first, that changed `page` (its name, see
  `triples/iri`), of those before sequence number `before`, if given."
  [log page {:keys [before limit]}]
  (mapv entry (query log "SELECT ?id ?seq ?data { ?id <urn:athens-log:page> " page " ;
                                                      <urn:athens-log:seq> ?seq ;
                                                      <urn:athens-log:edn> ?data "
                     (when before (str "FILTER(?seq < " before ")"))
                     "} ORDER BY DESC(?seq) LIMIT " limit)))


(defn as-of
  "The part of a SELECT that asks the ledger as it was after entry `seq`, or nil when
  there is no such entry."
  [log seq]
  (when-some [{:keys [t]} (first (query log "PREFIX f: <https://ns.flur.ee/db#>
                                             SELECT ?t { ?op <urn:athens-log:seq> " seq " .
                                                         << ?op <urn:athens-log:seq> ?seq >> f:t ?t }"))]
    (fluree/as-of log t)))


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


(defn facts
  "The graph that the ledger holds: a row with `:s`, `:p` and `:o` for each triple,
  without those of the log itself."
  [log]
  (into []
        (comp (map :p)
              (remove #(string/starts-with? (str %) "urn:athens-log:"))
              (mapcat (fn [p]
                        (map #(assoc % :p p) (query log "SELECT ?s ?o { ?s <" p "> ?o }"))))
              ;; `triples/lasting`
              (remove #(string/starts-with? (str (:s %)) "urn:athens-log:")))
        (query log "SELECT DISTINCT ?p { ?s ?p ?o }")))


(defn count-of
  "How many things in the ledger of `config` have this attribute, or 0 when there is no
  such ledger."
  [config attribute]
  (let [connection (fluree/connect config)]
    (if (fluree/ledger? connection)
      ;; Without the one of `triples/lasting`.
      (dec (:n (first (query connection "SELECT (COUNT(?s) AS ?n) { ?s " (triples/iri attribute) " ?o }"))))
      0)))
