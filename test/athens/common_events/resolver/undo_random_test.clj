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


(defn- same?
  "Whether `back` is `before` again. A page that was made before the one that its title
  names has no link to it, and gets one when both are made again."
  [before back]
  (let [[was is] (map state [before back])
        added    (remove (:links was) (:links is))]
    (and (= (dissoc was :links) (dissoc is :links))
         (every? (:links is) (:links was))
         (every? (fn [[from to]]
                   (some-> (:node/title (d/entity back [:block/uid from])) (string/includes? (str "[[" to "]]"))))
                 added))))


(defn- event
  "`op` as an event, with ids from the one seed."
  [^Random random op]
  (assoc (common-events/build-atomic-event op) :event/id (java.util.UUID. (.nextLong random) (.nextLong random))))


(def ^:private titles ["A" "on [[A]]" "over [[on [[A]]]]" "B" "C" "K1" "K2" "New"])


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
      :paste           (when uid (bfs/build-paste-op db uid uid [#:block{:string (text) :children [#:block{:string (text)}]} #:block{:string (text)}]))
      :split           (when uid (all (cons (atomic/make-block-save-op uid word) (make {:block/uid uid :relation :first}))))
      :move            (when uid (atomic/make-block-move-op uid (place)))
      :move-many       (when uid (all (for [u (distinct [uid (pick uids) (pick uids)])] (atomic/make-block-move-op u (place)))))
      :remove          (when uid (atomic/make-block-remove-op uid))
      :open            (when uid (atomic/make-block-open-op uid (.nextBoolean random)))
      :page-new        (atomic/make-page-new-op (pick ["New" "Newer"]))
      :page-rename     (when title (graph-ops/build-page-rename-op db title (pick ["R1" "R2"])))
      ;; Not into a page that has the title in its own: that one would name itself.
      :page-merge      (when title (atomic/make-page-merge-op title (pick (remove #(string/includes? % (str "[[" title "]]")) pages))))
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


(defn- makes-what-a-title-names?
  "Whether there is a new page that the title of an older one names already. That one can
  get a link to it, and then the undo rightly keeps the new page, and is no way back."
  [before after]
  (let [[old all] (map #(set (d/q '[:find [?t ...] :where [_ :node/title ?t]] %)) [before after])]
    (some (fn [title] (some #(string/includes? % (str "[[" title "]]")) old)) (remove old all))))


(defn- edits
  "`n` edits that apply, as [graph before, event] pairs, and the graph after them."
  [random db n kinds word]
  (loop [db db, done [], tries (* 20 n)]
    (if (or (= n (count done)) (zero? tries))
      [done db]
      (let [event (some->> (random-edit random db kinds word) (event random))
            next  (when event (try (after db event) (catch Exception _ nil)))]
        (if (and next (not= (state db) (state next)) (not (makes-what-a-title-names? db next)))
          (recur next (conj done [db event]) (dec tries))
          (recur db done (dec tries)))))))


(defn- shuffled
  [random coll]
  (let [items (java.util.ArrayList. ^java.util.Collection coll)]
    (java.util.Collections/shuffle items random)
    (vec items)))


(defn- small-graph
  [random blocks]
  (let [start (reduce (fn [db title] (after db (event random (atomic/make-page-new-op title)))) common-db/empty-db (shuffled random (butlast titles)))]
    (second (edits random start blocks [:new :new :save :paste :move :shortcut-new] "first"))))


(defn- undone
  [random db [before event]]
  (assoc (undo/build-undo-event db before event) :event/id (java.util.UUID. (.nextLong ^Random random) (.nextLong ^Random random))))


(deftest alone-everything-comes-back-and-goes-again
  (dotimes [_ 150]
    (let [seed         (System/nanoTime)
          random       (Random. seed)
          start        (small-graph random 14)
          [done end]   (edits random start 5 kinds "then")
          walk         (fn [db stack]
                         (reduce (fn [[db others] [before _ :as edit]]
                                   (let [undo (undone random db edit)
                                         back (do (resolver/check-new-event db undo) (after db undo))]
                                     (when-not (same? before back)
                                       (is (= [nil nil] (take 2 (data/diff (state before) (state back))))
                                           (str "seed " seed " " (pr-str (:event/op (second edit)) (graph-ops/extract-atomics (:event/op undo))))))
                                     [back (cons [db undo] others)]))
                                 [db ()]
                                 stack))
          [back redos] (walk end (reverse done))]
      (is (same? start back) (str "seed " seed))
      (when-not (some (fn [[db redo]] (makes-what-a-title-names? db (after db redo))) redos)
        (is (same? end (first (walk back redos))) (str "seed " seed))))))


(defn- words
  "The texts of a graph that have `word` in them."
  [db word]
  (into #{} (filter #(string/includes? % word)) (d/q '[:find [?s ...] :where [_ :block/string ?s]] db)))


(defn- without-links
  "The first word. The link after it can change with the name of a page, or become text
  when the page goes."
  [text]
  (some->> text (re-find #"^\w*")))


(defn- things
  "What there is to know of each block and page, by uid."
  [db]
  (into {} (for [[e uid] (d/q '[:find ?e ?uid :where [?e :block/uid ?uid]] db)
                 :let    [{:block/keys [string open key] :node/keys [title] :as thing} (d/entity db e)]]
             ;; What a title names can get another name, or go.
             [uid {:title  (some->> title (re-find #"^(?:on|over)\b|^.*"))
                   :text   (without-links string)
                   :full   string
                   :open   open
                   :parent (:block/uid (common-db/child-of-or-property-of thing))
                   :slot   (:block/uid key)}])))


(defn- wrongs
  "What an undo of the edit from `before` to `left` did wrong, when it made `back` of `now`."
  [before left now back]
  (let [[before left now back :as graphs] (map things [before left now back])
        titles  (fn [things] (into #{} (keep :title) (vals things)))
        links   (fn [things] (for [{:keys [full]} (vals things), [_ uid] (re-seq #"\(\((\w+)\)\)" (or full ""))] [uid full]))
        on-page (fn [things uid] (last (take-while things (take 100 (iterate #(:parent (things %)) uid)))))
        rest?   (fn [uid] (let [page (on-page before uid)] (some #(= page (on-page before %)) (filter now (keys before)))))]
    (concat
      (for [[uid is] now
            :let     [was (left uid)]
            what     [:title :text :open :parent :slot]
            :when    (and (or (nil? was) (not= (what was) (what is)))
                          (not= (what is) (what (back uid)))
                          ;; A new block goes also when someone folded it.
                          (not (and (= :open what) (nil? (before uid)) (nil? (back uid)))))]
        [:lost-of-others uid what (map #(what (% uid)) graphs)])
      (for [[uid is] before
            what     [:title :text :open :parent :slot]
            :when    (and (= (what is) (what (left uid)) (what (now uid)))
                          (now uid)
                          (not= (what is) (what (back uid))))]
        [:changed-for-nothing uid what (map #(what (% uid)) graphs)])
      (for [[uid {:keys [title text]}] before
            :when (and (nil? title) (nil? (left uid)) (rest? uid)
                       (not= text (:text (or (now uid) (back uid)))))]
        [:not-back uid text])
      (for [[uid text] (links back) :when (not (or (back uid) (some #{[uid text]} (links now))))]
        [:link-to-nothing uid text])
      (for [title (titles back) :when (not (or ((titles before) title) ((titles now) title)))]
        [:page-from-nowhere title])
      (for [uid (keys back) :when (nil? (:title (back (on-page back uid))))]
        [:on-no-page uid]))))


(deftest together-nobody-loses-what-they-wrote
  (dotimes [_ 400]
    (let [seed       (System/nanoTime)
          random     (Random. seed)
          ;; With fewer blocks more often the same one.
          start      (small-graph random (+ 3 (.nextInt random 11)))
          [[mine] _] (edits random start 1 kinds "mine")
          left       (after start (second mine))
          [_ now]    (edits random left (inc (.nextInt random 3)) kinds "theirs")
          undo       (undone random now mine)
          wrongs     (wrongs start left now (after now undo))]
      (when (seq wrongs)
        (is (= [] wrongs) (str "seed " seed " " (pr-str (:event/op (second mine)) (graph-ops/extract-atomics (:event/op undo)))))))))


(deftest what-came-back-meanwhile-is-left-alone
  (dotimes [_ 100]
    (let [seed       (System/nanoTime)
          random     (Random. seed)
          start      (small-graph random 14)
          [[mine] _] (edits random start 1 [:remove :page-remove :page-merge] "mine")
          restored   (let [db (after start (second mine))] (after db (undone random db mine)))
          [_ now]    (edits random restored 3 [:save] "theirs")
          back       (after now (undone random now mine))]
      (is (= (words now "theirs") (words back "theirs")) (str "seed " seed)))))
