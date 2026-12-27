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
    [athens.features.records.core           :as records]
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


(deftest a-title-with-a-link-has-it-again
  (let [links #(d/q '[:find ?from ?to :where [?a :block/refs ?b] [?a :node/title ?from] [?b :node/title ?to]] %)]
    ;; Pages get a random uid, and the order of those must not matter.
    (dotimes [_ 10]
      (let [db (reduce edit common-db/empty-db (concat (map atomic-ops/make-page-new-op ["A" "B" "on [[A]]" "over [[on [[A]]]]"])
                                                       (for [title ["A" "on [[A]]"]]
                                                         (atomic-ops/make-block-new-op title {:page/title title :relation :last}))
                                                       (map atomic-ops/make-shortcut-new-op ["A" "over [[on [[A]]]]"])))]
        (doseq [op [(atomic-ops/make-page-rename-op "A" "Z")
                    (atomic-ops/make-page-remove-op "A")
                    (atomic-ops/make-page-merge-op "A" "B")
                    (atomic-ops/make-page-merge-op "on [[A]]" "A")
                    (composite/make-consequence-op {:op/type :test} [(atomic-ops/make-page-remove-op "A")
                                                                     (atomic-ops/make-page-rename-op "B" "A")])]
                :let [event (common-events/build-atomic-event op)
                      after (:db (resolver/apply-event db event))
                      undo  (undo/build-undo-event after db event)
                      back  (:db (resolver/apply-event after undo))]]
          (testing (pr-str op)
            (is (nil? (resolver/check-new-event after undo)))
            (is (= (common-db/get-sidebar-titles db) (common-db/get-sidebar-titles back)))
            (is (not= (pages db) (pages after)))
            (is (= (pages db) (pages back)))
            (is (= (links db) (links back)))))))))


(deftest new-pages-that-name-each-other-go
  (dotimes [_ 10]
    (let [db    (edit common-db/empty-db (atomic-ops/make-page-new-op "Page"))
          event (common-events/build-atomic-event
                  (composite/make-consequence-op {:op/type :test} (map atomic-ops/make-page-new-op ["A" "on [[A]]" "over [[on [[A]]]]"])))
          after (:db (resolver/apply-event db event))]
      (is (= (pages db) (pages (:db (resolver/apply-event after (undo/build-undo-event after db event)))))))))


(deftest what-links-to-something-that-goes
  (let [db (reduce edit common-db/empty-db
                   [(atomic-ops/make-page-new-op "A")
                    (atomic-ops/make-page-new-op "on [[A]]")
                    (atomic-ops/make-block-new-op "b" {:page/title "A" :relation :last})
                    (atomic-ops/make-block-save-op "b" "text")
                    (atomic-ops/make-page-new-op "about ((b))")
                    (atomic-ops/make-block-new-op "c" {:page/title "on [[A]]" :relation :last})
                    (atomic-ops/make-block-save-op "c" "see [[on [[A]]]]")])]
    (testing "can be a title"
      (is (= #{"on A" "about text"} (set (keys (pages (edit db (atomic-ops/make-page-remove-op "A")))))))
      (is (= #{"A" "on [[A]]" "about text"} (set (keys (pages (edit db (atomic-ops/make-block-remove-op "b"))))))))
    (testing "can be a title and a text around it"
      (let [event (common-events/build-atomic-event (atomic-ops/make-block-save-op "c" "other"))
            db    (edit db (atomic-ops/make-block-move-op "c" {:page/title "about ((b))" :relation :last}))
            now   (reduce edit (:db (resolver/apply-event db event))
                          [(atomic-ops/make-page-remove-op "on [[A]]") (atomic-ops/make-page-remove-op "A")])
            back  (:db (resolver/apply-event now (undo/build-undo-event now db event)))]
        (is (= "see on A" (common-db/get-block-string back "c")))))))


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


(deftest a-shortcut-can-name-a-page-that-was-made-later
  ;; Its title has no link to that page, so a new name for that page leaves it as it is.
  (let [db    (reduce edit common-db/empty-db (concat (map atomic-ops/make-page-new-op ["on [[A]]" "A" "B" "C"])
                                                      (map atomic-ops/make-shortcut-new-op ["on [[A]]" "A" "B"])))
        event (common-events/build-atomic-event
                (composite/make-consequence-op {:op/type :test} [(atomic-ops/make-page-rename-op "A" "Z")
                                                                 (atomic-ops/make-shortcut-move-op "on [[A]]" {:page/title "B" :relation :after})]))
        after (:db (resolver/apply-event db event))
        undo  (undo/build-undo-event after db event)]
    (is (nil? (resolver/check-new-event db event)))
    (is (nil? (resolver/check-new-event after undo)))
    (is (= ["on [[A]]" "A" "B"] (common-db/get-sidebar-titles (:db (resolver/apply-event after undo)))))
    (is (thrown? Exception (resolver/check-new-event db (common-events/build-atomic-event (atomic-ops/make-shortcut-move-op "C" {:page/title "B" :relation :after})))))))


(deftest shortcuts-keep-their-order-after-a-page-with-one-is-deleted
  (let [db (reduce edit common-db/empty-db
                   (concat (for [title ["A" "B" "C" "D"]] (atomic-ops/make-page-new-op title))
                           (for [title ["A" "B" "C"]] (atomic-ops/make-shortcut-new-op title))
                           [(atomic-ops/make-page-remove-op "A") (atomic-ops/make-shortcut-new-op "D")]))]
    (is (= ["B" "C" "D"] (common-db/get-sidebar-titles db)))))


(def ^:private shared
  "Page P has x, y and z. y has the property K with the value v, and c in that."
  (reduce edit common-db/empty-db
          (concat (map atomic-ops/make-page-new-op ["P" "Q" "K" "Bob"])
                  [(atomic-ops/make-block-new-op "x" {:page/title "P" :relation :last})
                   (atomic-ops/make-block-save-op "x" "ask [[Bob]]")
                   (atomic-ops/make-block-new-op "y" {:page/title "P" :relation :last})
                   (atomic-ops/make-block-new-op "v" {:block/uid "y" :relation {:page/title "K"}})
                   (atomic-ops/make-block-save-op "v" "important")
                   (atomic-ops/make-block-new-op "c" {:block/uid "v" :relation :last})
                   (atomic-ops/make-block-new-op "z" {:page/title "P" :relation :last})])))


(defn- undone-after
  "The graph after my op, those of someone else, and undoing mine."
  [mine & theirs]
  (first (apply undone shared mine theirs)))


(defn- parent-of
  [db uid]
  (:block/uid (common-db/get-parent db [:block/uid uid])))


(defn- text-of
  [db uid]
  (common-db/get-block-string db uid))


(deftest a-deleted-text-always-comes-back
  (testing "as a block below, when its property has another value now"
    (let [db (undone-after (atomic-ops/make-block-remove-op "v")
                           (atomic-ops/make-block-new-op "w" {:block/uid "y" :relation {:page/title "K"}}))]
      (is (= ["important" ["v"] "v"] [(text-of db "v") (common-db/get-children-uids db [:block/uid "y"]) (parent-of db "c")]))
      (is (= "w" (get-in (common-db/get-block db [:block/uid "y"]) [:block/properties "K" :block/uid])))))
  (testing "and when there is no such property any more"
    (let [db (undone-after (atomic-ops/make-block-remove-op "v") (atomic-ops/make-page-remove-op "K"))]
      (is (= ["important" "y" "v"] [(text-of db "v") (parent-of db "v") (parent-of db "c")]))))
  (testing "on the page that got the rest of its page"
    (let [db (undone-after (atomic-ops/make-block-remove-op "x") (atomic-ops/make-page-merge-op "P" "Q"))]
      (is (= ["ask [[Bob]]" (common-db/get-page-uid db "Q")] [(text-of db "x") (parent-of db "x")])))))


(deftest a-text-that-comes-back-calls-pages-what-they-are-called-now
  (doseq [mine [(atomic-ops/make-block-save-op "x" "ask nobody") (atomic-ops/make-block-remove-op "x")]]
    (testing "a page with another name"
      (let [db (undone-after mine (atomic-ops/make-page-rename-op "Bob" "Robert"))]
        (is (= ["ask [[Robert]]" nil] [(text-of db "x") (common-db/get-page-uid db "Bob")]))))
    (testing "a page that is gone"
      (let [db (undone-after mine (atomic-ops/make-page-remove-op "Bob"))]
        (is (= ["ask Bob" nil] [(text-of db "x") (common-db/get-page-uid db "Bob")])))))
  (testing "and another name is not another text"
    (let [db (undone-after (atomic-ops/make-block-save-op "z" "see [[Bob]]") (atomic-ops/make-page-rename-op "Bob" "Robert"))]
      (is (= "" (text-of db "z"))))))


(deftest what-someone-changed-since-is-left-as-it-is
  (testing "a name"
    (is (some? (common-db/get-page-uid (undone-after (atomic-ops/make-page-rename-op "Bob" "Bobby")
                                                     (atomic-ops/make-page-rename-op "Bobby" "Robert"))
                                       "Robert"))))
  (testing "a value"
    (is (= "w" (get-in (common-db/get-block (undone-after (atomic-ops/make-block-move-op "v" {:page/title "Q" :relation :last})
                                                          (atomic-ops/make-block-new-op "w" {:block/uid "y" :relation {:page/title "K"}}))
                                            [:block/uid "y"])
                       [:block/properties "K" :block/uid])))))


(deftest something-new-goes-when-nobody-changed-it
  (let [new-block (composite/make-consequence-op {:op/type :test}
                                                 [(atomic-ops/make-block-new-op "n" {:page/title "P" :relation :last})
                                                  (atomic-ops/make-block-new-op "below" {:block/uid "n" :relation :last})])
        there?    (fn [db uid] (some? (d/entity db [:block/uid uid])))]
    (testing "also when someone folded it"
      (is (not (there? (undone-after new-block (atomic-ops/make-block-open-op "n" false)) "n"))))
    (testing "and stays, with all in it, when someone moved it"
      (let [db (undone-after new-block (atomic-ops/make-block-move-op "n" {:page/title "Q" :relation :last}))]
        (is (= [true true] (map #(there? db %) ["n" "below"])))))
    (testing "a page stays when it is a shortcut now, or has another name"
      (doseq [[name theirs] {"New"   (atomic-ops/make-shortcut-new-op "New")
                             "Newer" (atomic-ops/make-page-rename-op "New" "Newer")}]
        (is (some? (common-db/get-page-uid (undone-after (atomic-ops/make-page-new-op "New") theirs) name)))))))


(deftest what-was-deep-down-comes-back-soon
  (let [deep   300
        db     (reduce edit shared (for [i (range deep)]
                                     (atomic-ops/make-block-new-op (str "deep" i) {:block/uid (if (zero? i) "z" (str "deep" (dec i))) :relation :last})))
        event  (common-events/build-atomic-event (atomic-ops/make-block-remove-op "deep0"))
        after  (:db (resolver/apply-event db event))
        _warm  (undo/build-undo-event after db event)
        start  (System/nanoTime)
        undo   (undo/build-undo-event after db event)]
    (is (= deep (count (filter #(= :block/new (:op/type %)) (graph-ops/extract-atomics (:event/op undo))))))
    (is (> 1000 (/ (- (System/nanoTime) start) 1e6)))))


(deftest a-link-to-something-that-is-gone-is-its-text
  (let [remove-z   (composite/make-consequence-op {:op/type :test} [(atomic-ops/make-block-remove-op "z")])
        start      (reduce edit shared [(atomic-ops/make-block-save-op "z" "the $$x$$")
                                        (atomic-ops/make-block-move-op "z" {:page/title "Q" :relation :last})
                                        (atomic-ops/make-block-save-op "x" "see ((z))")])]
    (testing "when what was linked to cannot come back"
      (let [[db] (undone start remove-z (atomic-ops/make-page-remove-op "Q"))]
        (is (= "see the $$x$$" (text-of db "x")))))
    (testing "when someone deleted it since"
      (let [[db] (undone start (atomic-ops/make-block-save-op "x" "hi") remove-z)]
        (is (= "see the $$x$$" (text-of db "x")))))
    (testing "and a link again when it came back"
      (is (= "see ((z))" (text-of (first (undone start remove-z)) "x"))))))


(defn- linked-blocks
  "Page P has a block for each of `texts`, by uid. Page Q has x, which says \"old\"."
  [texts]
  (reduce edit common-db/empty-db
          (concat (map atomic-ops/make-page-new-op ["P" "Q"])
                  (for [uid (keys texts)] (atomic-ops/make-block-new-op uid {:page/title "P" :relation :last}))
                  (for [[uid text] texts] (atomic-ops/make-block-save-op uid text))
                  [(atomic-ops/make-block-new-op "x" {:page/title "Q" :relation :last})
                   (atomic-ops/make-block-save-op "x" "old")])))


(defn- saved-and-undone
  "The text of x when I save `text` in it, after what others did, and after undoing mine."
  [db text & since]
  (let [mine (atomic-ops/make-block-save-op "x" text)]
    [(text-of (reduce edit db (cons mine since)) "x")
     (text-of (first (apply undone db mine since)) "x")]))


(deftest a-text-with-links-to-blocks-that-are-gone-is-undone
  (let [remove-p (atomic-ops/make-page-remove-op "P")
        db       (linked-blocks {"b1" "one ((b2))" "b2" "two"})]
    (testing "when the blocks link to each other"
      (is (= ["see one two" "old"] (saved-and-undone db "see ((b1))" remove-p))))
    (testing "whether they went at once or one by one"
      (is (= ["see one two" "old"]
             (saved-and-undone db "see ((b1))" (atomic-ops/make-block-remove-op "b2") (atomic-ops/make-block-remove-op "b1"))
             (saved-and-undone db "see ((b1))" (atomic-ops/make-block-remove-op "b1") (atomic-ops/make-block-remove-op "b2")))))
    (testing "when it has more than one link"
      (is (= ["one two, two and two" "old"] (saved-and-undone db "((b1)), ((b2)) and ((b2))" remove-p))))
    (testing "when it links to the page too"
      (is (= ["one two on P" "old"] (saved-and-undone db "((b1)) on [[P]]" remove-p))))
    (testing "when a page in the text of the block has another name since"
      (let [db (linked-blocks {"b1" "ask [[Q]]"})]
        (is (= ["see ask [[R]]" "old"]
               (saved-and-undone db "see ((b1))" (atomic-ops/make-page-rename-op "Q" "R") remove-p)))))
    (testing "in a circle"
      (is (= ["one two " "old"]
             (saved-and-undone (linked-blocks {"b1" "one ((b2))" "b2" "two ((b1))"}) "((b1))" remove-p))))))


(deftest blocks-that-all-link-to-each-other-can-go
  (let [uids  (map #(str "k" %) (range 30))
        all   (into {} (for [uid uids] [uid (apply str uid (for [other uids :when (not= uid other)] (str " ((" other "))")))]))
        chain (into {"b500" "end"} (for [i (range 500)] [(str "b" i) (str "((b" (inc i) ")) ((b" (inc i) "))")]))]
    (doseq [[db start] [[(linked-blocks all) "((k0))"] [(linked-blocks chain) "((b0))"]]
            :let       [remove-p (atomic-ops/make-page-remove-op "P")
                        begin    (System/nanoTime)
                        old      (edit db (atomic-ops/make-block-save-op "x" start))
                        gone     (edit old remove-p)
                        [back]   (undone old (atomic-ops/make-block-save-op "x" "hi") remove-p)]]
      (is (> 100000 (count (text-of gone "x"))))
      (is (= (text-of gone "x") (text-of back "x")) "undo writes what the delete would have")
      (is (> 5e9 (- (System/nanoTime) begin))))))


(deftest a-page-that-is-the-name-of-a-property-stays
  (let [mine (composite/make-consequence-op {:op/type :test} [(atomic-ops/make-page-new-op "New")
                                                              (atomic-ops/make-block-save-op "x" "about [[New]]")])
        db   (undone-after mine (atomic-ops/make-block-move-op "x" {:block/uid "y" :relation {:page/title "New"}}))]
    (is (some? (common-db/get-page-uid db "New")))
    (is (= "ask [[Bob]]" (text-of db "x")) "and the text is undone")))


(deftest a-page-of-someone-else-is-not-mine-because-of-its-title
  (testing "is not taken away"
    (is (some? (common-db/get-page-uid (undone-after (atomic-ops/make-page-new-op "New")
                                                     (atomic-ops/make-page-remove-op "New")
                                                     (atomic-ops/make-page-new-op "New"))
                                       "New"))))
  (testing "is not renamed"
    (is (= (common-db/get-page-uid shared "P")
           (common-db/get-page-uid (undone-after (atomic-ops/make-page-rename-op "Q" "R")
                                                 (atomic-ops/make-page-remove-op "R")
                                                 (atomic-ops/make-page-rename-op "P" "R"))
                                   "R")))))


(deftest a-page-that-comes-back-is-the-same-page
  (let [remove (common-events/build-atomic-event (atomic-ops/make-page-remove-op "P"))
        after  (:db (resolver/apply-event shared remove))
        undo   (undo/build-undo-event after shared remove)]
    (is (= (common-db/get-page-uid shared "P")
           (common-db/get-page-uid (:db (resolver/apply-event after undo)) "P")))
    (is (nil? (resolver/check-new-event after undo)))))


(deftest in-a-part-of-the-graph
  ;; What a text names goes to a page of which nothing is here.
  (let [steps  [(atomic-ops/make-page-new-op "Work")
                (atomic-ops/make-page-new-op "Far")
                (atomic-ops/make-block-new-op "far" {:page/title "Far" :relation :last})
                (atomic-ops/make-block-new-op "named" {:page/title "Work" :relation :last})
                (atomic-ops/make-block-save-op "named" "its text")
                (atomic-ops/make-block-new-op "b" {:page/title "Work" :relation :last})
                (atomic-ops/make-block-save-op "b" "see ((named))")]
        server (reduce edit common-db/empty-db steps)
        client (records/graph (remove #(= "far" (:block/uid %)) (records/all server)))
        told   (fn [client before event]
                 (let [{:keys [db tx-data]} (resolver/apply-event before event)
                       change               (records/for-part client (records/changed before db tx-data) (constantly false))]
                   [(:db-after (d/with client (records/tx client change))) db]))
        away   (common-events/build-atomic-event (atomic-ops/make-block-move-op "named" {:block/uid "far" :relation :last}))]
    (doseq [[what op] {"a text"  (atomic-ops/make-block-save-op "b" "other")
                       "a block" (atomic-ops/make-block-remove-op "b")}
            :let [event            (common-events/build-atomic-event op)
                  [client' server] (told client server event)
                  [client' server] (told client' server away)
                  undone           (:db (resolver/apply-event server (undo/build-undo-event client' client event)))]]
      (testing what
        (is (= "see ((named))" (common-db/get-block-string undone "b")))))
    (testing "needs what it changed, what the text names, and all beside what it took away"
      (let [work (common-db/get-page-uid client "Work")
            of   #(set (undo/reads-to-undo client (common-events/build-atomic-event %)))]
        (is (= #{[:heading "b"] [:heading "named"]} (of (atomic-ops/make-block-save-op "b" "other"))))
        (is (= #{[:heading "b"] [:heading "named"] [:block work]} (of (atomic-ops/make-block-remove-op "b"))))))))
