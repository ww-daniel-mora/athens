(ns athens.common-events.resolver.undo-test
  (:require
    [athens.common-db                       :as common-db]
    [athens.common-events                   :as common-events]
    [athens.common-events.bfs               :as bfs]
    [athens.common-events.graph.atomic      :as atomic-ops]
    [athens.common-events.graph.composite   :as composite]
    [athens.common-events.graph.ops         :as graph-ops]
    [athens.common-events.resolver.atomic   :as resolver]
    [athens.common-events.resolver.undo     :as undo]
    [athens.self-hosted.op-log-test-helpers :as op-log-helpers]
    [clojure.test                           :refer [deftest is testing]]
    [datascript.core                        :as d]))


(defn- edit
  [db op]
  (:db (resolver/apply-event db (common-events/build-atomic-event op))))


(defn- pages
  [db]
  (into {} (for [title (d/q '[:find [?t ...] :where [_ :node/title ?t]] db)]
             [title (common-db/get-internal-representation db [:node/title title])])))


(deftest an-edit-of-many-steps-is-undone-as-a-whole
  (dotimes [_ 60]
    (let [seed   (System/nanoTime)
          random (java.util.Random. seed)
          ;; A name or a shortcut is undone by rules of its own.
          step   (fn [[db ops]]
                   (let [op (op-log-helpers/random-op random db)]
                     (if (every? #(#{:block/new :block/save :block/move :block/remove :block/open :page/new} (:op/type %))
                                 (graph-ops/extract-atomics op))
                       (try [(edit db op) (conj ops op)]
                            (catch Exception _ [db ops]))
                       [db ops])))
          [before] (nth (iterate step [(edit common-db/empty-db (atomic-ops/make-page-new-op "Page")) []]) 40)
          [_ ops]  (nth (iterate step [before []]) 12)
          event  (common-events/build-atomic-event (composite/make-consequence-op {:op/type :test} ops))
          after  (:db (resolver/apply-event before event))]
      (is (= (pages before)
             (pages (:db (resolver/apply-event after (undo/build-undo-event after before event)))))
          (str "seed " seed)))))


(defn- apply-and-undo
  "The pages after the op, and after undoing it."
  [db op]
  (let [event (common-events/build-atomic-event op)
        after (:db (resolver/apply-event db event))]
    [(pages after)
     (pages (:db (resolver/apply-event after (undo/build-undo-event after db event))))]))


(deftest links-to-what-comes-back-are-links-again
  (let [db (reduce edit common-db/empty-db
                   [(atomic-ops/make-page-new-op "Page")
                    (atomic-ops/make-page-new-op "Other")
                    (atomic-ops/make-block-new-op "outer" {:page/title "Page" :relation :last})
                    (atomic-ops/make-block-new-op "inner" {:block/uid "outer" :relation :last})
                    (atomic-ops/make-block-save-op "inner" "text")
                    (atomic-ops/make-block-new-op "near" {:page/title "Page" :relation :last})
                    (atomic-ops/make-block-save-op "near" "see ((inner))")
                    (atomic-ops/make-block-new-op "far" {:page/title "Other" :relation :last})
                    (atomic-ops/make-block-save-op "far" "see ((inner)) on [[Page]]")])]
    (doseq [[what op] {"a block"               (atomic-ops/make-block-remove-op "outer")
                       "a page"                (atomic-ops/make-page-remove-op "Page")
                       "a block and its links" (composite/make-consequence-op {:op/type :selected/delete}
                                                                              [(atomic-ops/make-block-remove-op "outer")
                                                                               (atomic-ops/make-block-remove-op "near")])}
            :let [[without back] (apply-and-undo db op)]]
      (testing (str "deleting " what)
        (is (not= (pages db) without))
        (is (= (pages db) back))))))


(deftest what-others-wrote-since-stays
  (let [db     (reduce edit common-db/empty-db
                       [(atomic-ops/make-page-new-op "Page")
                        (atomic-ops/make-page-new-op "Other")
                        (atomic-ops/make-block-new-op "gone" {:page/title "Page" :relation :last})
                        (atomic-ops/make-block-save-op "gone" "text")
                        (atomic-ops/make-block-new-op "far" {:page/title "Other" :relation :last})
                        (atomic-ops/make-block-save-op "far" "see ((gone)) on [[Page]]")
                        (atomic-ops/make-block-new-op "child" {:page/title "Page" :relation :last})])
        undone (fn [op & since]
                 (let [event (common-events/build-atomic-event op)
                       now   (reduce edit (:db (resolver/apply-event db event)) since)]
                   (:db (resolver/apply-event now (undo/build-undo-event now db event)))))]
    (doseq [op [(atomic-ops/make-block-remove-op "gone")
                (atomic-ops/make-page-remove-op "Page")
                (atomic-ops/make-page-merge-op "Page" "Other")]]
      (testing (:op/type op)
        (testing "in a block that had a link"
          (is (= "mine" (common-db/get-block-string (undone op (atomic-ops/make-block-save-op "far" "mine")) "far"))))
        (testing "also when they deleted that block"
          (let [back (undone op (atomic-ops/make-block-remove-op "far"))]
            (is (= "text" (common-db/get-block-string back "gone")))
            (is (nil? (common-db/e-by-av back :block/uid "far")))))))
    (testing "and what they deleted of a merged page"
      (let [back (undone (atomic-ops/make-page-merge-op "Page" "Other") (atomic-ops/make-block-remove-op "child"))]
        (is (= ["gone"] (common-db/get-children-uids back [:node/title "Page"])))))))


(defn- undone
  "The graph after `op` on `db`, then what others did, then undoing `op`. Second whether
  undoing did anything."
  [db op & since]
  (let [event (common-events/build-atomic-event op)
        now   (reduce edit (:db (resolver/apply-event db event)) since)
        undo  (undo/build-undo-event now db event)]
    [(if (undo/nothing? undo) now (:db (resolver/apply-event now undo)))
     (not (undo/nothing? undo))]))


(deftest what-others-wrote-in-it-is-not-taken-away
  (let [db     (reduce edit common-db/empty-db
                       [(atomic-ops/make-page-new-op "Page")
                        (atomic-ops/make-block-new-op "a" {:page/title "Page" :relation :last})
                        (atomic-ops/make-block-save-op "a" "one")
                        (atomic-ops/make-block-new-op "bobs" {:page/title "Page" :relation :last})])
        save   (atomic-ops/make-block-save-op "a" "two")
        new    (atomic-ops/make-block-new-op "b" {:page/title "Page" :relation :last})
        page   (atomic-ops/make-page-new-op "New")
        string #(common-db/get-block-string (first %1) %2)]
    (testing "a text"
      (is (= "two and more" (string (undone db save (atomic-ops/make-block-save-op "a" "two and more")) "a")))
      (is (false? (second (undone db save (atomic-ops/make-block-save-op "a" "two and more")))))
      (is (= "one" (string (undone db save (atomic-ops/make-block-save-op "bobs" "x")) "a"))))
    (testing "a new block"
      (is (= "x" (string (undone db new (atomic-ops/make-block-save-op "b" "x")) "b")))
      (is (= "" (string (undone db new (atomic-ops/make-block-new-op "in" {:block/uid "b" :relation :last})) "in")))
      (is (= "" (string (undone db new (atomic-ops/make-block-move-op "bobs" {:block/uid "b" :relation :last})) "bobs")))
      (is (nil? (string (undone db new) "b"))))
    (testing "a new page"
      (let [there? #(some? (common-db/get-page-uid (first %) "New"))]
        (is (there? (undone db page (atomic-ops/make-block-new-op "in" {:page/title "New" :relation :last}))))
        (is (there? (undone db page (atomic-ops/make-block-save-op "bobs" "[[New]]"))))
        (is (there? (undone db page (atomic-ops/make-block-new-op "value" {:block/uid "bobs" :relation {:page/title "New"}}))))
        (is (there? (undone db (graph-ops/build-block-save-op db "a" "[[New]]") (atomic-ops/make-block-save-op "a" "[[New]] and more"))))
        (is (not (there? (undone db page))))
        (is (not (there? (undone db (graph-ops/build-block-save-op db "a" "[[New]]")))))))
    (testing "of a paste, only the block where they wrote stays"
      (let [paste  (bfs/build-paste-op db "a" "a" [#:block{:string "first"} #:block{:string "second"}])
            [first-uid second-uid] (->> (graph-ops/extract-atomics paste) (filter #(= :block/new (:op/type %))) (map #(-> % :op/args :block/uid)))
            after  (undone db paste (atomic-ops/make-block-save-op second-uid "theirs"))]
        (is (nil? (string after first-uid)))
        (is (= "theirs" (string after second-uid)))))))


(deftest what-is-below-a-property-keeps-its-order
  (let [db    (reduce edit common-db/empty-db
                      [(atomic-ops/make-page-new-op "Page")
                       (atomic-ops/make-page-new-op "Steps")
                       (atomic-ops/make-block-new-op "top" {:page/title "Page" :relation :last})
                       (atomic-ops/make-block-new-op "steps" {:block/uid "top" :relation {:page/title "Steps"}})
                       (atomic-ops/make-block-new-op "two" {:block/uid "steps" :relation :first})
                       (atomic-ops/make-block-new-op "one" {:block/uid "steps" :relation :first})])
        event (common-events/build-atomic-event (atomic-ops/make-block-remove-op "top"))
        after (:db (resolver/apply-event db event))
        back  (:db (resolver/apply-event after (undo/build-undo-event after db event)))]
    (is (= ["one" "two"] (common-db/get-children-uids back [:block/uid "steps"])))))


(deftest undoing-a-large-paste-works-out-no-graphs
  (let [db    (reduce edit common-db/empty-db [(atomic-ops/make-page-new-op "Page")
                                               (atomic-ops/make-block-new-op "a" {:page/title "Page" :relation :first})])
        event (common-events/build-atomic-event (bfs/build-paste-op db "a" "a" (conj (vec (for [i (range 50)] #:block{:string (str "row " i)}))
                                                                                     #:block{:string "a [[New page]]"})))
        after (:db (resolver/apply-event db event))
        calls (atom 0)
        apply-event resolver/apply-event
        undone (with-redefs [resolver/apply-event (fn [& args] (swap! calls inc) (apply apply-event args))]
                 (undo/build-undo-event after db event))]
    (is (= (pages db) (pages (:db (resolver/apply-event after undone)))))
    (is (> 5 @calls))))


(deftest what-was-there-already-stays
  (let [db    (reduce edit common-db/empty-db [(atomic-ops/make-page-new-op "Page")
                                               (atomic-ops/make-block-new-op "a" {:page/title "Page" :relation :first})])
        undone (fn [op]
                 (let [event (common-events/build-atomic-event op)
                       after (:db (resolver/apply-event db event))]
                   (pages (:db (resolver/apply-event after (undo/build-undo-event after db event))))))]
    (testing "undoing the making of a page that was there"
      (is (= (pages db) (undone (atomic-ops/make-page-new-op "Page")))))
    (testing "undoing the making of a block that was there"
      (is (= (pages db) (undone (atomic-ops/make-block-new-op "a" {:page/title "Page" :relation :last})))))))


(deftest a-page-comes-back-with-the-properties-that-it-names
  (let [db   (reduce edit common-db/empty-db
                     [(atomic-ops/make-page-new-op "Page")
                      (atomic-ops/make-page-new-op "Size")
                      (atomic-ops/make-page-new-op "Length")
                      (atomic-ops/make-block-new-op "a" {:page/title "Page" :relation :last})
                      (atomic-ops/make-block-new-op "size" {:block/uid "a" :relation {:page/title "Size"}})
                      (atomic-ops/make-block-save-op "size" "12")
                      (atomic-ops/make-block-new-op "length" {:block/uid "a" :relation {:page/title "Length"}})
                      (atomic-ops/make-block-save-op "length" "7")])]
    (doseq [op [(atomic-ops/make-page-remove-op "Size")
                (atomic-ops/make-page-merge-op "Size" "Length")
                (atomic-ops/make-page-rename-op "Size" "Width")]]
      (is (= (pages db) (pages (first (undone db op)))) (:op/type op)))))


(deftest what-was-in-something-that-is-gone-goes-to-its-end
  (let [db (reduce edit common-db/empty-db
                   [(atomic-ops/make-page-new-op "Page")
                    (atomic-ops/make-block-new-op "a" {:page/title "Page" :relation :last})
                    (atomic-ops/make-block-new-op "b" {:block/uid "a" :relation :last})
                    (atomic-ops/make-block-save-op "b" "text")])
        [back _] (undone db (atomic-ops/make-block-remove-op "b") (atomic-ops/make-block-remove-op "a"))]
    (is (= ["b"] (common-db/get-children-uids back [:node/title "Page"])))
    (is (= "text" (common-db/get-block-string back "b")))))


(deftest shortcuts-keep-their-order-after-a-page-with-one-is-deleted
  (let [db (reduce edit common-db/empty-db
                   (concat (for [title ["A" "B" "C" "D"]] (atomic-ops/make-page-new-op title))
                           (for [title ["A" "B" "C"]] (atomic-ops/make-shortcut-new-op title))
                           [(atomic-ops/make-page-remove-op "A") (atomic-ops/make-shortcut-new-op "D")]))]
    (is (= ["B" "C" "D"] (common-db/get-sidebar-titles db)))))
