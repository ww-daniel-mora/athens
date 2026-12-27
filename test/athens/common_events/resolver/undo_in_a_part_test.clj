(ns athens.common-events.resolver.undo-in-a-part-test
  "Someone who has a part of the graph makes an edit, others make theirs, and the first is
  undone. The graph of the server has to be the same as with the whole graph here."
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.graph.atomic    :as atomic-ops]
    [athens.common-events.graph.composite :as composite]
    [athens.common-events.resolver.atomic :as resolver]
    [athens.common-events.resolver.undo   :as undo]
    [athens.features.graph.impl.parts     :as parts]
    [athens.features.records.core         :as records]
    [athens.self-hosted.parts             :as server-parts]
    [clojure.test                         :refer [deftest is testing]]
    [datascript.core                      :as d])
  (:import
    (java.util
      Random)))


;; The client: `[parts db]`

(defn- receive
  "The client after something that the server said. `narrow` tells what of that goes in."
  [[parts db] change narrow]
  (let [taken (narrow db change)
        db    (:db-after (d/with db (records/tx db taken)))]
    [(parts/told parts db change taken) db]))


(defn- hears
  [[parts :as client] change]
  (receive client change #(records/for-part %1 %2 (partial parts/whole? parts))))


(defn- start
  [server]
  (receive [parts/none common-db/empty-db] {:put (records/pages server) :remove []} (fn [_ change] change)))


(defn- ask
  [[parts db] server question]
  (loop [client [(parts/ask parts question) db], after nil]
    (let [{:keys [uids next]} (server-parts/uids server question after 5)
          [parts db :as client] (receive client {:put (server-parts/records server uids) :remove []} (fn [_ change] change))]
      (if next
        (recur client next)
        [(parts/answered parts question) db]))))


(defn- with-reads
  "The client when all that these reads need is here."
  [client server reads]
  (loop [[parts db :as client] client, tries 0]
    (let [questions (distinct (mapcat #(parts/all-missing parts db %) reads))]
      (when (< 200 tries)
        (throw (ex-info "Asks for ever." {:questions questions})))
      (if (empty? questions)
        client
        (recur (reduce #(ask %1 server %2) client questions) (inc tries))))))


(defn- undo-event
  "The event that undoes `event`, and the client that worked it out, as the app does it."
  [client server before event]
  (loop [client (with-reads client server (undo/reads-to-undo before event)), tries 0]
    (let [db        (second client)
          undo      (undo/build-undo-event db before event)
          reads     (undo/reads-to-make db undo)
          all-here? (empty? (mapcat #(parts/all-missing (first client) db %) reads))]
      (if (or all-here? (< 20 tries))
        [undo client]
        (recur (with-reads client server reads) (inc tries))))))


;; The server

(defn- change
  "The graph after an event, and what the server says of it. Nil when it refuses it."
  [server event]
  (try
    (let [{:keys [db tx-data]} (resolver/apply-event server event)]
      [db (records/changed server db tx-data)])
    (catch Exception _ nil)))


(defn- undone
  [server event]
  (if (undo/nothing? event) server (first (change server event))))


(defn- content
  [db]
  (into {}
        (for [record (records/all db)
              :let   [uid (or (:page/uid record) (:block/uid record))]]
          [uid [(dissoc record :block/edited :page/edited :block/created :page/created :block/order)
                (common-db/get-children-uids db [:block/uid uid])]])))


(defn- event
  [& ops]
  (common-events/build-atomic-event (composite/make-consequence-op {:op/type :test} ops)))


(defn- block
  [uid position string]
  [(atomic-ops/make-block-new-op uid position) (atomic-ops/make-block-save-op uid string)])


(defn- server-with
  [ops]
  (reduce (fn [server op] (first (change server (event op)))) common-db/empty-db ops))


(defn- differs
  "What is not the same after the undo with a part of the graph and with the whole graph, or
  nil. `others` are the events that others make between the edit and the undo."
  [client server edit others]
  (let [client          (with-reads client server (undo/reads-to-make (second client) edit))
        before          (second client)
        [server' said]  (change server edit)
        [client after]  (reduce (fn [[client server] event]
                                  (if-some [[server said] (change server event)]
                                    [(hears client said) server]
                                    [client server]))
                                [(hears client said) server']
                                others)
        [undo client]   (undo-event client after before edit)
        whole           (content (undone after (undo/build-undo-event after server edit)))
        part            (content (undone after undo))]
    (or (when-not (= whole part)
          {:whole (into {} (remove (fn [[uid thing]] (= thing (part uid)))) whole)
           :part  (into {} (remove (fn [[uid thing]] (= thing (whole uid)))) part)})
        (when-some [wrong (seq (remove #(records/in? after %) (records/all (second client))))]
          {:not-as-on-the-server wrong}))))


(deftest a-property-that-both-pages-have
  (let [server (server-with (concat (map atomic-ops/make-page-new-op ["Trip" "Journey" "Status"])
                                    (block "s1" {:page/title "Trip" :relation {:page/title "Status"}} "waiting")
                                    (block "n" {:block/uid "s1" :relation :last} "a note")
                                    (block "s2" {:page/title "Journey" :relation {:page/title "Status"}} "gone")))]
    (is (nil? (differs (start server) server (event (atomic-ops/make-page-merge-op "Trip" "Journey")) []))
        "comes back when a merge of them is undone")))


(deftest a-value-of-a-property-whose-page-goes
  (let [server (server-with (concat (map atomic-ops/make-page-new-op ["Trip" "Other" "Status"])
                                    (block "s1" {:page/title "Trip" :relation {:page/title "Status"}} "waiting")
                                    (block "n" {:block/uid "s1" :relation :last} "a note")
                                    (block "o" {:page/title "Other" :relation :last} "see ((s1)) and ((n))")))]
    (is (nil? (differs (start server) server (event (atomic-ops/make-page-remove-op "Status")) []))
        "has the links to it again when that is undone")))


;; Any edit

(defn- some-of
  [^Random random things]
  (when (seq things) (nth (vec things) (.nextInt random (count things)))))


(defn- blocks
  [db]
  (sort (keep :block/uid (records/all db))))


(defn- random-text
  [^Random random db titles]
  (str "x" (.nextInt random 9)
       (when (zero? (.nextInt random 2)) (str " [[" (some-of random titles) "]]"))
       (when-some [uid (and (zero? (.nextInt random 3)) (some-of random (blocks db)))] (str " ((" uid "))"))))


(defn- random-position
  [^Random random db titles]
  (let [property {:page/title (some-of random titles)}
        uid      (some-of random (blocks db))]
    (if (or (nil? uid) (zero? (.nextInt random 3)))
      {:page/title (some-of random titles) :relation (some-of random [:first :last property])}
      {:block/uid uid :relation (some-of random [:first :last :before :after property])})))


(defn- random-event
  [^Random random db new-uid]
  (let [titles (sort (map :page/title (records/pages db)))
        text   (random-text random db titles)
        uid    (or (some-of random (blocks db)) "none")
        title  (some-of random titles)]
    (apply event
           (case (.nextInt random 9)
             (0 1) (block new-uid (random-position random db titles) text)
             2     [(atomic-ops/make-block-move-op uid (random-position random db titles))]
             (3 4) [(atomic-ops/make-block-remove-op uid)]
             5     [(atomic-ops/make-block-save-op uid text)]
             6     [(atomic-ops/make-page-rename-op title (str "Page " new-uid))]
             7     [(atomic-ops/make-page-merge-op title (some-of random titles))]
             8     [(atomic-ops/make-page-remove-op title)]))))


(defn- trial
  [seed]
  (let [random (Random. seed)
        titles (map #(str "T" %) (range 5))
        server (server-with (map atomic-ops/make-page-new-op titles))
        server (reduce (fn [server n]
                         (or (first (change server (apply event (block (str "b" n) (random-position random server titles) (random-text random server titles)))))
                             server))
                       server
                       (range (+ 5 (.nextInt random 12))))
        client (with-reads (start server) server [[:block (some-of random (sort (map :v (d/datoms server :aevt :block/uid))))]])
        edit   (first (filter #(some? (change server %)) (repeatedly #(random-event random (second client) "mine"))))
        [_ others] (reduce (fn [[server others] n]
                             (let [other (random-event random server (str "theirs" n))]
                               (if-some [[server] (change server other)] [server (conj others other)] [server others])))
                           [(first (change server edit)) []]
                           (range (.nextInt random 4)))]
    (differs client server edit others)))


(deftest any-edit
  (doseq [seed (range 300)]
    (testing (str "seed " seed)
      (is (nil? (trial seed))))))
