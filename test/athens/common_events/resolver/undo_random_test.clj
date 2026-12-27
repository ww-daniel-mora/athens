(ns athens.common-events.resolver.undo-random-test
  "Undo and redo of random edits of every kind."
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.bfs             :as bfs]
    [athens.common-events.graph.atomic    :as atomic]
    [athens.common-events.graph.composite :as composite]
    [athens.common-events.graph.ops       :as graph-ops]
    [athens.common-events.resolver.atomic :as resolver]
    [athens.common-events.resolver.undo   :as undo]
    [clojure.data                         :as data]
    [clojure.string                       :as string]
    [clojure.test                         :refer [deftest is]]
    [datascript.core                      :as d])
  (:import
    (java.util
      Random)))


(defn- state
  "All that people see of a graph."
  [db]
  {:pages     (into {} (for [title (d/q '[:find [?t ...] :where [_ :node/title ?t]] db)]
                         [title (common-db/get-internal-representation db [:node/title title])]))
   :links     (into #{} (d/q '[:find ?from ?to
                               :where
                               [?a :block/refs ?b] [?a :block/uid ?from]
                               (or-join [?b ?to] [?b :node/title ?to] (and [?b :block/string] [?b :block/uid ?to]))]
                             db))
   :shortcuts (common-db/get-sidebar-titles db)})


(defn- event
  "`op` as an event, with ids from the one seed."
  [^Random random op]
  (assoc (common-events/build-atomic-event op) :event/id (java.util.UUID. (.nextLong random) (.nextLong random))))


(def ^:private titles ["A" "B" "C" "K1" "K2" "New"])


(defn- random-edit
  "An edit of one of `kinds`, with `word` in what it writes. Nil when there is nothing
  to do it to."
  [^Random random db kinds word]
  (let [pick   #(when (seq %) (nth (vec %) (.nextInt random (count %))))
        uids   (sort (d/q '[:find [?u ...] :where [?b :block/uid ?u] [?b :block/string]] db))
        pages  (sort (d/q '[:find [?t ...] :where [_ :node/title ?t]] db))
        bar    (common-db/get-sidebar-titles db)
        fresh  #(str "u" (Long/toHexString (.nextLong random)))
        text   #(string/join " " [word (pick ["" (str "[[" (pick titles) "]]") (str "((" (pick uids) "))") "#B"])])
        [uid title] [(pick uids) (pick pages)]
        place  (fn []
                 (pick (remove nil?
                               [{:page/title title :relation (pick [:first :last])}
                                (when-some [key (pick (filter #{"K1" "K2"} pages))]
                                  (pick [{:page/title title :relation {:page/title key}}
                                         (when uid {:block/uid (pick uids) :relation {:page/title key}})]))
                                (when uid {:block/uid (pick uids) :relation (pick [:first :last :before :after])})])))
        make   (fn [place]
                 (let [new (fresh)]
                   [(atomic/make-block-new-op new place) (graph-ops/build-block-save-op db new (text))]))
        all    #(composite/make-consequence-op {:op/type :test} (vec %))]
    (case (pick kinds)
      :save            (when uid (graph-ops/build-block-save-op db uid (text)))
      :new             (all (make (place)))
      :paste           (when (some-> uid (->> (vector :block/uid) (d/entity db)) :block/order) (bfs/build-paste-op db uid uid [#:block{:string (text) :children [#:block{:string (text)}]} #:block{:string (text)}]))
      :split           (when uid (all (cons (atomic/make-block-save-op uid word) (make {:block/uid uid :relation :first}))))
      :move            (when uid (atomic/make-block-move-op uid (place)))
      :move-many       (when uid (all (for [u (distinct [uid (pick uids) (pick uids)])] (atomic/make-block-move-op u (place)))))
      :remove          (when uid (atomic/make-block-remove-op uid))
      :open            (when uid (atomic/make-block-open-op uid (.nextBoolean random)))
      :page-new        (atomic/make-page-new-op (pick ["New" "Newer"]))
      :page-rename     (when title (graph-ops/build-page-rename-op db title (pick ["R1" "R2"])))
      :page-merge      (when title (atomic/make-page-merge-op title (pick pages)))
      :page-remove     (when title (atomic/make-page-remove-op title))
      :shortcut-new    (when-some [title (pick (remove (set bar) pages))] (atomic/make-shortcut-new-op title))
      :shortcut-remove (when-some [title (pick bar)] (atomic/make-shortcut-remove-op title))
      :shortcut-move   (when (< 1 (count bar)) (atomic/make-shortcut-move-op (pick bar) {:page/title (pick bar) :relation (pick [:before :after])})))))


(def ^:private kinds
  [:save :save :new :new :paste :split :move :move-many :remove :open :page-new :page-rename :page-merge :page-remove
   :shortcut-new :shortcut-remove :shortcut-move])


(defn- after
  [db event]
  (:db (resolver/apply-event db event)))


(defn- edits
  "`n` edits that apply, as [graph before, event] pairs, and the graph after them."
  [random db n kinds word]
  (loop [db db, done [], tries (* 20 n)]
    (if (or (= n (count done)) (zero? tries))
      [done db]
      (let [event (some->> (random-edit random db kinds word) (event random))
            next  (when event (try (after db event) (catch Exception _ nil)))]
        (if (and next (not= (state db) (state next)))
          (recur next (conj done [db event]) (dec tries))
          (recur db done (dec tries)))))))


(defn- small-graph
  [random]
  (let [start (reduce (fn [db title] (after db (event random (atomic/make-page-new-op title)))) common-db/empty-db (butlast titles))]
    (second (edits random start 14 [:new :new :save :paste :move :shortcut-new] "first"))))


(defn- undone
  [random db [before event]]
  (assoc (undo/build-undo-event db before event) :event/id (java.util.UUID. (.nextLong ^Random random) (.nextLong ^Random random))))


(deftest alone-everything-comes-back-and-goes-again
  (dotimes [_ 150]
    (let [seed         (System/nanoTime)
          random       (Random. seed)
          start        (small-graph random)
          [done end]   (edits random start 5 kinds "then")
          walk         (fn [db stack]
                         (reduce (fn [[db others] [before _ :as edit]]
                                   (let [undo (undone random db edit)
                                         back (after db undo)]
                                     (when-not (= (state before) (state back))
                                       (is (= [nil nil] (take 2 (data/diff (state before) (state back))))
                                           (str "seed " seed " " (pr-str (:event/op (second edit)) (graph-ops/extract-atomics (:event/op undo))))))
                                     [back (cons [db undo] others)]))
                                 [db ()]
                                 stack))
          [back redos] (walk end (reverse done))]
      (is (= (state start) (state back)) (str "seed " seed))
      (is (= (state end) (state (first (walk back redos)))) (str "seed " seed)))))


(defn- words
  "The texts of a graph that have `word` in them."
  [db word]
  (into #{} (filter #(string/includes? % word)) (d/q '[:find [?s ...] :where [_ :block/string ?s]] db)))


(deftest together-nobody-loses-what-they-wrote
  (dotimes [_ 200]
    (let [seed       (System/nanoTime)
          random     (Random. seed)
          start      (small-graph random)
          [[mine] _] (edits random start 1 kinds "mine")
          [_ now]    (edits random (after start (second mine)) 3 [:save :new :paste :split :move :page-new :page-rename :shortcut-new] "theirs")
          back       (after now (undone random now mine))
          plain      (fn [db] (sort (map #(string/replace % #"\[\[.*|\(\(.*|#.*" "") (words db "theirs"))))]
      ;; Links in what they wrote can change with the name of a page.
      (when-not (= (plain now) (plain back))
        (is (= (plain now) (plain back)) (str "seed " seed " " (pr-str (:event/op (second mine)))))))))


(deftest what-came-back-meanwhile-is-left-alone
  (dotimes [_ 100]
    (let [seed       (System/nanoTime)
          random     (Random. seed)
          start      (small-graph random)
          [[mine] _] (edits random start 1 [:remove :page-remove :page-merge] "mine")
          restored   (let [db (after start (second mine))] (after db (undone random db mine)))
          [_ now]    (edits random restored 3 [:save] "theirs")
          back       (after now (undone random now mine))]
      (is (= (words now "theirs") (words back "theirs")) (str "seed " seed)))))
