(ns athens.common-events.atomic-ops.page-new-test
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.fixture         :as fixture]
    [athens.common-events.graph.atomic    :as atomic-graph-ops]
    [athens.common-events.graph.composite :as composite-ops]
    [athens.common-events.graph.ops       :as graph-ops]
    [athens.common-events.resolver.atomic :as atomic-resolver]
    [clojure.test                         :as t]))


(t/use-fixtures :each (partial fixture/integration-test-fixture []))


(t/deftest page-new-atomic-test
  (t/testing "page/new when page didn't exist yet"
    (let [test-title "test page title"
          save!      #(->> (atomic-graph-ops/make-page-new-op test-title)
                           fixture/op-resolve-transact!)]
      (t/is (nil? (common-db/get-page-document @@fixture/connection [:node/title test-title])))
      (save!)
      (t/is (common-db/get-page-document @@fixture/connection [:node/title test-title]))))

  (t/testing "page/new daily page resolves to special uid"
    (let [title "October 22, 2021"
          uid   "10-22-2021"]
      (->> (atomic-graph-ops/make-page-new-op title)
           fixture/op-resolve-transact!)
      (t/is (= uid (common-db/get-page-uid @@fixture/connection title))))))


(t/deftest page-new-on-a-day-that-does-not-exist
  ;; "February 30, 2021" is not a day, so it is an ordinary page: it must not
  ;; take the uid of the real day it used to be read as, nor touch that day.
  (let [note       "February 28, 2021"
        impossible "February 30, 2021"]
    (fixture/op-resolve-transact! (atomic-graph-ops/make-page-new-op note))
    (fixture/op-resolve-transact! (atomic-graph-ops/make-block-new-op "kept-block-uid" {:page/title note :relation :first}))
    (let [before (common-db/get-page-document @@fixture/connection [:node/title note])]
      (fixture/op-resolve-transact! (atomic-graph-ops/make-page-new-op impossible))
      (let [after (common-db/get-page-document @@fixture/connection [:node/title note])]
        (t/testing "the real day keeps its title and uid"
          (t/is (= note (:node/title after)))
          (t/is (= "02-28-2021" (:block/uid after))))
        (t/testing "the real day keeps its children"
          (t/is (= (:block/children before) (:block/children after))))
        (t/testing "the impossible day is a page of its own"
          (t/is (some? (common-db/get-page-document @@fixture/connection [:node/title impossible])))
          (t/is (not= "02-28-2021" (common-db/get-page-uid @@fixture/connection impossible))))))))


(t/deftest a-new-event-never-renames-a-page
  ;; A renamed day page keeps its day's uid, which the day's title resolves to.
  (let [day     "March 13, 2021"
        renamed "Renamed day"
        check   #(atomic-resolver/check-new-event @@fixture/connection (common-events/build-atomic-event %))]
    (fixture/op-resolve-transact! (atomic-graph-ops/make-page-new-op day))
    (t/testing "a page that exists may be asked for again"
      (t/is (nil? (check (atomic-graph-ops/make-page-new-op day)))))
    (fixture/op-resolve-transact! (atomic-graph-ops/make-page-rename-op day renamed))
    (fixture/op-resolve-transact! (atomic-graph-ops/make-block-new-op "linking-block" {:page/title renamed :relation :first}))
    (doseq [[label op] [["on its own" (atomic-graph-ops/make-page-new-op day)]
                        ["for a link in a saved block" (graph-ops/build-block-save-op @@fixture/connection "linking-block" (str "[[" day "]]"))]]]
      (t/testing label
        (t/is (thrown-with-msg? #?(:clj clojure.lang.ExceptionInfo :cljs cljs.core/ExceptionInfo)
                                #"uid belongs to another page or block"
                (check op)))))
    (t/testing "with a uid that something has"
      (doseq [uid ["linking-block" (common-db/get-page-uid @@fixture/connection renamed)]]
        (t/is (thrown-with-msg? #?(:clj clojure.lang.ExceptionInfo :cljs cljs.core/ExceptionInfo)
                                #"uid belongs to another page or block"
                (check (atomic-graph-ops/make-page-new-op "With a uid" uid))))))
    (t/testing "any other page may be made"
      (t/is (nil? (check (atomic-graph-ops/make-page-new-op "Another page")))))))


(t/deftest page-new-uid-comes-from-the-event
  ;; Each client, the server and every replay of the event log resolve the
  ;; event for themselves, and have to agree on the uid.
  (let [event   (assoc (common-events/build-atomic-event (atomic-graph-ops/make-page-new-op "same everywhere"))
                       :event/id #uuid "6f1c2a10-0000-4000-8000-0123456789ab")
        resolve #(let [conn (common-db/create-conn)]
                   (atomic-resolver/resolve-transact! conn event)
                   (common-db/get-page-uid @conn "same everywhere"))]
    ;; A literal, so the JVM and the browser build are held to one value.
    (t/is (= "3456789ab-29377943" (resolve)))
    (t/is (= (resolve) (resolve)))))


(t/deftest page-new-composite-test
  (t/testing "that `:page/new` with block uid generates composite ops when page doesn't exist."
    (let [page-title  "page 1 title"
          page-new-op (graph-ops/build-page-new-op @@fixture/connection page-title "uid")]
      (t/is (= :composite/consequence (:op/type page-new-op))))))


(t/deftest undo-page-new-atomic
  (t/testing "page/new when page didn't exist yet"
    (let [test-title "test page title"
          save!      #(->> (atomic-graph-ops/make-page-new-op test-title)
                           (fixture/op-resolve-transact!))]
      ;; setup
      (t/is (nil? (common-db/get-page-document @@fixture/connection [:node/title test-title])))
      (let [[db evt] (save!)]
        ;; new page
        (t/is (common-db/get-page-document @@fixture/connection [:node/title test-title]))
        ;; undo (remove page)
        (let [[db' evt'] (fixture/undo! db evt)]
          (t/is (nil? (common-db/get-page-document @@fixture/connection [:node/title test-title])))
          (fixture/undo! db' evt')
          (t/is (common-db/get-page-document @@fixture/connection [:node/title test-title])))))))


(t/deftest undo-page-new-composite
  (t/testing "page/new when page didn't exist yet"
    (let [test-title   "test-title"
          block-uid    "block-uid"
          save!        #(->> (graph-ops/build-page-new-op @@fixture/connection test-title block-uid)
                             (fixture/op-resolve-transact!))]
      ;; setup
      (t/is (nil? (common-db/get-page-document @@fixture/connection [:node/title test-title])))
      (t/is (nil? (common-db/get-block @@fixture/connection [:block/uid block-uid])))
      (let [[db evt] (save!)]
        ;; new page
        (t/is (common-db/get-page-document @@fixture/connection [:node/title test-title]))
        (t/is (common-db/get-block @@fixture/connection [:block/uid block-uid]))
        ;; undo (remove page)
        (let [[db' evt'] (fixture/undo! db evt)]
          (t/is (nil? (common-db/get-page-document @@fixture/connection [:node/title test-title])))
          (t/is (nil? (common-db/get-block @@fixture/connection [:block/uid block-uid])))
          ;; redo
          (fixture/undo! db' evt')
          (t/is (common-db/get-page-document @@fixture/connection [:node/title test-title]))
          (t/is (common-db/get-block @@fixture/connection [:block/uid block-uid])))))))


(t/deftest a-new-event-does-what-it-says
  (let [refused? (fn [op]
                   (try (atomic-resolver/check-new-event @@fixture/connection (common-events/build-atomic-event op))
                        false
                        (catch #?(:clj Exception :cljs :default) _ true)))
        move     (fn [title target] (atomic-graph-ops/make-shortcut-move-op title {:page/title target :relation :after}))]
    (run! fixture/op-resolve-transact!
          (concat (map atomic-graph-ops/make-page-new-op ["A" "B" "C"])
                  (map atomic-graph-ops/make-shortcut-new-op ["A" "B"])))
    (t/testing "an op for a block is not for a page"
      (let [uid (common-db/get-page-uid @@fixture/connection "A")]
        (t/is (refused? (atomic-graph-ops/make-block-save-op uid "text")))
        (t/is (refused? (atomic-graph-ops/make-block-remove-op uid)))))
    (t/testing "a uid is of one page or block, whatever the ops before did"
      (let [a      (common-db/get-page-uid @@fixture/connection "A")
            b      (common-db/get-page-uid @@fixture/connection "B")
            page   atomic-graph-ops/make-page-new-op
            block  #(atomic-graph-ops/make-block-new-op %1 {:page/title %2 :relation :last})
            save   #(atomic-graph-ops/make-block-save-op % "text")
            rename (atomic-graph-ops/make-page-rename-op "A" "D")
            all    #(composite-ops/make-consequence-op {:op/type :test} %)]
        (doseq [ops [[(page "D" "")]
                     [(page "D" "u") (page "E" "u")]
                     [(block "u" "B") (page "D" "u")]
                     [(page "D" "u") (block "u" "B")]
                     [(page "D" "u") (save "u")]
                     [rename (page "A" a)]
                     [(page "D" "u") (page "D" "v") (page "E" "u")]
                     [(atomic-graph-ops/make-page-merge-op "A" "B") (page "A" b)]
                     ;; What "D" is after the name went to it.
                     [rename (atomic-graph-ops/make-page-rename-op "D" "E") (page "D" a)]]]
          (t/is (refused? (all ops)) (pr-str ops)))
        (doseq [ops [[(page "D" "u") (page "D" "u")]
                     [(page "D" "u") (block "w" "D") (save "w")]
                     [(atomic-graph-ops/make-page-remove-op "A") (page "A" a)]
                     [rename (page "A" "u")]
                     [(atomic-graph-ops/make-page-merge-op "A" "B") (page "A" a)]
                     [rename (page "D" "B")]
                     [(page "D") (page "D" b)]
                     [rename (atomic-graph-ops/make-page-remove-op "D") (page "D" a)]
                     [(page "D") (page "E") (block "w" "E")]]]
          (t/is (not (refused? (all ops))) (pr-str ops)))))
    (t/testing "a shortcut is moved next to another one"
      (t/is (not (refused? (move "A" "B"))))
      (t/is (refused? (move "A" "C")))
      (t/is (refused? (move "C" "A")))
      (t/is (refused? (move "A" "A"))))
    (t/testing "also one that the same event makes"
      (t/is (not (refused? (composite-ops/make-consequence-op {:op/type :test} [(atomic-graph-ops/make-shortcut-new-op "C") (move "C" "A")])))))))
