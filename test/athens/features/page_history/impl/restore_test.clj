(ns athens.features.page-history.impl.restore-test
  (:require
    [athens.common-db                       :as common-db]
    [athens.common-events                   :as common-events]
    [athens.common-events.graph.atomic      :as atomic-ops]
    [athens.common-events.graph.composite   :as composite]
    [athens.common-events.graph.ops         :as graph-ops]
    [athens.common-events.resolver.atomic   :as resolver]
    [athens.common-events.resolver.undo     :as undo]
    [athens.features.graph.impl.parts       :as parts]
    [athens.features.page-history.impl.film :as film]
    [athens.features.page-history.impl.restore :as restore]
    [athens.features.records.core           :as records]
    [athens.self-hosted.op-log-test-helpers :as op-log-helpers]
    [clojure.string                       :as string]
    [clojure.test                           :refer [deftest is testing]]
    [datascript.core                        :as d]))


(defn- after
  [db event]
  (let [conn (d/conn-from-db db)]
    (resolver/resolve-transact! conn event)
    @conn))


(defn- edit
  [db op]
  (after db (common-events/build-atomic-event op)))


(defn- document
  [db uid]
  (common-db/get-internal-representation db [:block/uid uid]))


(defn- restore-event
  "`time` is that of the version. Without it, every block counts as made since."
  ([db uid document] (restore-event db uid document 0))
  ([db uid document time]
   (common-events/build-atomic-event (composite/make-consequence-op {:op/type :page-history/restore} (restore/ops db uid document time)))))


(defn- plain
  "The document without uids, and without empty lists of children or properties."
  [document]
  (letfn [(block
            [{:block/keys [children properties string open?]}]
            [(or string "") (not (false? open?)) (mapv block children) (update-vals (or properties {}) block)])]
    (block document)))


(defn- page-uid
  [db]
  (common-db/get-page-uid db "Page"))


(defn- new-page
  []
  (reduce edit common-db/empty-db
          [(atomic-ops/make-page-new-op "Page")
           (atomic-ops/make-page-new-op "Elsewhere")
           (atomic-ops/make-block-new-op "a" {:page/title "Page" :relation :last})
           (atomic-ops/make-block-new-op "b" {:page/title "Page" :relation :last})
           (atomic-ops/make-block-new-op "c" {:block/uid "b" :relation :last})
           (atomic-ops/make-block-save-op "a" "one")
           (atomic-ops/make-block-save-op "c" "three")]))


(defn- mentions-what-came-later?
  "Whether a text of `then` links to a block that is on the page `now`, but was not at
  that time. Real blocks have a time, and such a one is not deleted."
  [then now]
  (let [uids  (fn [document] (into #{} (keep :block/uid) (tree-seq map? #(concat (:block/children %) (vals (:block/properties %))) document)))
        texts (pr-str then)]
    (boolean (some #(string/includes? texts (str "((" % "))")) (remove (uids then) (uids now))))))


(deftest random-pages-come-back-and-one-undo-takes-it-back
  (dotimes [_ 60]
    (let [seed   (System/nanoTime)
          random (java.util.Random. seed)
          start  (new-page)
          uid    (page-uid start)
          graphs (->> start
                      (iterate (fn [db]
                                 (try (edit db (op-log-helpers/random-op random db))
                                      (catch Exception _ db))))
                      (take 60)
                      (take-while #(common-db/get-page-title % uid))
                      vec)
          now   (peek graphs)
          then  (->> (repeatedly #(document (nth graphs (.nextInt random (count graphs))) uid))
                     (remove #(mentions-what-came-later? % (document now uid)))
                     first)
          event (restore-event now uid then)
          back  (after now event)]
      (is (= (plain then) (plain (document back uid))) (str "seed " seed))
      (is (= (plain (document now uid))
             (plain (document (after back (undo/build-undo-event back now event)) uid)))
          (str "undo, seed " seed)))))


(deftest restoring
  (let [db   (new-page)
        uid  (page-uid db)
        then (document db uid)]
    (testing "a page that did not change is no edit"
      (is (= [] (restore/ops db uid then 0))))
    (testing "brings a deleted block back under its own uid, so that links to it work"
      (let [back (after (edit db (atomic-ops/make-block-remove-op "b")) (restore-event (edit db (atomic-ops/make-block-remove-op "b")) uid then))]
        (is (= then (document back uid)))))
    (testing "leaves a block that is on another page now, and makes a copy"
      (let [moved (edit db (atomic-ops/make-block-move-op "b" {:page/title "Elsewhere" :relation :first}))
            back  (after moved (restore-event moved uid then))]
        (is (= (plain then) (plain (document back uid))))
        (is (= (document moved (common-db/get-page-uid db "Elsewhere"))
               (document back (common-db/get-page-uid db "Elsewhere"))))))
    (testing "keeps the name of the page"
      (let [renamed (edit db (graph-ops/build-page-rename-op db "Page" "New"))]
        (is (= [] (restore/ops renamed uid then 0)))))))


(deftest a-block-that-is-on-a-page-that-is-not-here
  (let [db      (new-page)
        uid     (page-uid db)
        then    (document db uid)
        moved   (edit db (atomic-ops/make-block-move-op "b" {:page/title "Elsewhere" :relation :first}))
        change  {:put (into (vec (records/pages moved)) (map #(records/of moved %)) ["a"]) :remove []}
        here    (:db-after (d/with common-db/empty-db (records/tx common-db/empty-db change)))
        parts   (parts/answered (parts/told parts/none here change change) {:near uid})
        missing (mapcat #(parts/all-missing parts here %) (restore/reads uid then))]
    (is (some #{{:near "b"}} missing) "is asked for before the restore, which would take it from there")))


(defn- edit-at
  [db time op]
  (after db (assoc (common-events/build-atomic-event op) :event/create-time time)))


(deftest what-was-written-elsewhere-is-not-deleted
  (let [db    (-> (new-page)
                  (edit-at 1000 (atomic-ops/make-block-new-op "note" {:page/title "Elsewhere" :relation :last}))
                  (edit-at 1000 (atomic-ops/make-block-save-op "note" "important"))
                  (edit-at 1000 (atomic-ops/make-block-save-op "a" "see ((note))")))
        uid   (page-uid db)
        then  (document db uid)
        back  (fn [now] (document (after now (restore-event now uid then 2000)) uid))
        uids  #(map :block/uid (:block/children %))]
    (testing "a block that moved here stays, and links to it still work"
      (let [page (back (edit-at db 3000 (atomic-ops/make-block-move-op "note" {:page/title "Page" :relation :last})))]
        (is (= ["a" "b" "note"] (uids page)))
        (is (= "see ((note))" (:block/string (first (:block/children page)))))))
    (testing "also from under a block that goes"
      (let [page (back (-> db
                           (edit-at 3000 (atomic-ops/make-block-new-op "new" {:page/title "Page" :relation :first}))
                           (edit-at 3000 (atomic-ops/make-block-move-op "note" {:block/uid "new" :relation :last}))))]
        (is (= ["a" "b" "note"] (uids page)))))
    (testing "a block that was written here since goes"
      (is (= then (back (edit-at db 3000 (atomic-ops/make-block-new-op "new" {:page/title "Page" :relation :last}))))))))


(deftest what-has-no-time-is-not-deleted
  (let [timeless #(after %1 (dissoc (common-events/build-atomic-event %2) :event/create-time))
        db       (new-page)
        uid      (page-uid db)
        note     (atomic-ops/make-block-new-op "note" {:page/title "Page" :relation :last})
        noted?   #(common-db/e-by-av % :block/uid "note")]
    (testing "a block of which it is not known when it was made"
      (let [now (timeless db note)]
        (is (noted? (after now (restore-event now uid (document db uid) 2000))))))
    (testing "any block, when that of the version is not known"
      (let [now (edit db note)]
        (is (noted? (after now (restore-event now uid (document db uid) nil))))))))


(deftest what-is-below-a-property-comes-back-in-its-order
  (let [db    (reduce edit (new-page)
                      [(atomic-ops/make-page-new-op "Steps")
                       (atomic-ops/make-block-new-op "steps" {:block/uid "a" :relation {:page/title "Steps"}})
                       (atomic-ops/make-block-new-op "two" {:block/uid "steps" :relation :first})
                       (atomic-ops/make-block-new-op "one" {:block/uid "steps" :relation :first})])
        uid   (page-uid db)
        gone  (edit db (atomic-ops/make-block-remove-op "a"))]
    (is (= ["one" "two"] (common-db/get-children-uids (after gone (restore-event gone uid (document db uid))) [:block/uid "steps"])))))


(deftest only-what-is-out-of-order-moves
  (let [uids  (map str (range 40))
        db    (reduce edit (edit common-db/empty-db (atomic-ops/make-page-new-op "Page"))
                      (for [u uids] (atomic-ops/make-block-new-op u {:page/title "Page" :relation :last})))
        uid   (page-uid db)
        moves (fn [& ops] (count (restore/ops (reduce edit db ops) uid (document db uid) 0)))]
    (is (= 1 (moves (atomic-ops/make-block-move-op "0" {:page/title "Page" :relation :last}))))
    (is (= 1 (moves (atomic-ops/make-block-move-op "39" {:page/title "Page" :relation :first}))))
    (is (= 2 (moves (atomic-ops/make-block-move-op "5" {:page/title "Page" :relation :last})
                    (atomic-ops/make-block-move-op "30" {:page/title "Page" :relation :first}))))))


(deftest comments-are-not-part-of-the-page
  (let [db        (new-page)
        uid       (page-uid db)
        then      (document db uid)
        thread    (fn [db block]
                    (reduce edit db [(graph-ops/build-block-new-op db (str "t" block) {:block/uid block :relation {:page/title ":comment/threads"}})
                                     (atomic-ops/make-block-save-op (str "t" block) "said")]))
        commented (edit (thread db "a") (atomic-ops/make-block-save-op "a" "new"))
        back      (after commented (restore-event commented uid then))]
    (testing "a block that is there keeps what was said since"
      (is (= "one" (common-db/get-block-string back "a")))
      (is (= "said" (common-db/get-block-string back "ta"))))
    (testing "a block that comes back has what had been said"
      (let [had  (thread db "a")
            gone (edit had (atomic-ops/make-block-remove-op "a"))]
        (is (= (document had uid) (document (after gone (restore-event gone uid (document had uid))) uid)))))))


(deftest films-start-and-end-at-the-versions
  (dotimes [_ 40]
    (let [seed   (System/nanoTime)
          random (java.util.Random. seed)
          start  (new-page)
          uid    (page-uid start)
          step   (fn [db] (try (edit db (op-log-helpers/random-op random db)) (catch Exception _ db)))
          lines  #(film/lines (document % uid))
          old    (nth (iterate step start) 20)
          new    (nth (iterate step old) 5)
          change (film/change (lines old) (lines new))]
      (is (= (lines new) (:lines (film/moment change (:length change)))) (str "seed " seed))
      (when (pos? (:length change))
        (is (every? (set (map :uid (lines old))) (map :uid (filter (comp seq :text) (:lines (film/moment change 0)))))))
      (doseq [n (range (inc (:length change)))
              :let [{:keys [lines cursor]} (film/moment change n)
                    line (first (filter #(= (:uid cursor) (:uid %)) lines))]
              :when cursor]
        (is (<= 0 (:caret cursor) (count (:text line))) (str "seed " seed " at " n))))))
