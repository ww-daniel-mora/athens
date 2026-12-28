(ns athens.common-events.resolver.apply-event-test
  "apply-event is what the browser, the server and a replay of the log share."
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.generators      :as generators]
    [athens.common-events.graph.atomic    :as atomic-ops]
    [athens.common-events.graph.composite :as composite-ops]
    [athens.common-events.resolver.atomic :as atomic-resolver]
    [athens.common-events.resolver.undo   :as undo]
    [clojure.test                         :refer [deftest is testing]]
    [clojure.test.check                   :as tc]
    [clojure.test.check.generators        :as gen]
    [clojure.test.check.properties        :as prop]
    [datascript.core                      :as d]))


(defn- attempt
  [db event]
  (try
    (:db (atomic-resolver/apply-event db event))
    (catch #?(:clj Exception :cljs :default) _
      nil)))


(deftest an-event-gives-the-same-db-however-it-is-applied
  (let [result
        (tc/quick-check
          #?(:clj 200 :cljs 10)
          (prop/for-all [steps (gen/vector generators/step 1 25)]
                        (let [conn (common-db/create-conn)]
                          (every? (fn [step]
                                    (let [event  (common-events/build-atomic-event (generators/op @conn step))
                                          before @conn
                                          once   (attempt before event)
                                          again  (attempt before event)]
                                      (if once
                                        (let [datoms (atomic-resolver/resolve-transact! conn event)]
                                          (and (= once again @conn)
                                               (generators/well-formed? @conn)
                                               ;; What the client does to roll back.
                                               (= (set (d/datoms before :eavt))
                                                  (set (d/datoms (d/db-with @conn (generators/reversed datoms)) :eavt)))))
                                        (and (nil? again)
                                             (try
                                               (atomic-resolver/resolve-transact! conn event)
                                               false
                                               (catch #?(:clj Exception :cljs :default) _
                                                 (identical? before @conn)))))))
                                  steps))))]
    (is (:pass? result) (pr-str (:shrunk result) (:seed result)))))


(deftest a-composite-that-fails-halfway-changes-nothing
  (let [conn   (common-db/create-conn)
        op     (composite-ops/make-consequence-op
                 {:op/type :test}
                 [(atomic-ops/make-page-new-op "Half")
                  (atomic-ops/make-block-save-op "missing" "text")])
        before @conn]
    (is (thrown? #?(:clj Exception :cljs :default)
          (atomic-resolver/resolve-transact! conn (common-events/build-atomic-event op))))
    (is (identical? before @conn))))


(defn- after
  [db op]
  (:db (atomic-resolver/apply-event db (common-events/build-atomic-event op))))


(defn- texts
  "The titles of a graph, and the texts of its blocks."
  [db]
  [(set (d/q '[:find [?t ...] :where [_ :node/title ?t]] db))
   (into {} (d/q '[:find ?uid ?s :where [?b :block/uid ?uid] [?b :block/string ?s]] db))])


(defn- graph
  "A graph with these pages, and a block `b` on the page `Page` that has `text`."
  [titles text]
  (reduce after
          common-db/empty-db
          (concat (map atomic-ops/make-page-new-op (cons "Page" titles))
                  [(atomic-ops/make-block-new-op "b" {:page/title "Page" :relation :last})
                   (atomic-ops/make-block-save-op "b" text)])))


(deftest a-title-that-another-page-has-stays-with-its-links
  (let [text "[[over [[on [[A]]]]]] [[on [[A]]]] #[[on [[A]]]] [[A]]"]
    (doseq [[what titles op titles-after text-after]
            [["a page that goes"
              ["A" "on [[A]]" "over [[on [[A]]]]" "on A"]
              (atomic-ops/make-page-remove-op "A")
              #{"Page" "on [[A]]" "over [[on [[A]]]]" "on A"}
              "[[over [[on [[A]]]]]] [[on [[A]]]] #[[on [[A]]]] A"]
             ["a new name"
              ["A" "on [[A]]" "over [[on [[A]]]]" "on [[Z]]"]
              (atomic-ops/make-page-rename-op "A" "Z")
              #{"Page" "Z" "on [[A]]" "over [[on [[A]]]]" "on [[Z]]"}
              "[[over [[on [[A]]]]]] [[on [[A]]]] #[[on [[A]]]] [[Z]]"]
             ["a merge"
              ["A" "on [[A]]" "over [[on [[A]]]]" "B" "on [[B]]"]
              (atomic-ops/make-page-merge-op "A" "B")
              #{"Page" "B" "on [[A]]" "over [[on [[A]]]]" "on [[B]]"}
              "[[over [[on [[A]]]]]] [[on [[A]]]] #[[on [[A]]]] [[B]]"]]]
      (testing what
        (let [db    (graph titles text)
              event (common-events/build-atomic-event op)
              done  (:db (atomic-resolver/apply-event db event))
              back  (:db (atomic-resolver/apply-event done (undo/build-undo-event done db event)))]
          (is (= [titles-after {"b" text-after}] (texts done)))
          (is (= (texts db) (texts back))))))))


(deftest a-title-that-another-page-still-has-is-not-taken-from-it
  ;; "on [[[[A]]]]" would become "on [[A]]", which "on [[A]]" has until the same event.
  (let [db (graph ["A" "on [[A]]" "on [[[[A]]]]"] "")]
    (is (= #{"Page" "on A" "on [[[[A]]]]"}
           (first (texts (after db (atomic-ops/make-page-remove-op "A"))))))))


(deftest two-titles-that-would-become-one-stay-two
  (let [db (graph ["A" "on [[A]]" "on #A"] "")]
    (is (= #{"Page" "on A" "on [[A]]"}
           (first (texts (after db (atomic-ops/make-page-remove-op "A"))))))))


(deftest a-block-goes-though-a-title-cannot-have-its-text
  (let [db (-> (graph ["x hello"] "hello")
               (after (atomic-ops/make-page-new-op "x ((b))")))]
    (is (= [#{"Page" "x hello" "x ((b))"} {}]
           (texts (after db (atomic-ops/make-block-remove-op "b")))))))
