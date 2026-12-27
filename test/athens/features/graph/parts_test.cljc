(ns athens.features.graph.parts-test
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.graph.atomic    :as atomic-ops]
    [athens.common-events.resolver.atomic :as resolver]
    [athens.features.graph.impl.parts     :as parts]
    [athens.features.records.core         :as records]
    [clojure.test                         :refer [deftest is testing]]
    [datascript.core                      :as d]))


(defn- change
  [db op time]
  (let [{after :db :keys [tx-data]} (resolver/apply-event db (assoc (common-events/build-atomic-event op) :event/create-time time))]
    [after (records/changed db after tx-data)]))


(defn- block
  [uid position string]
  [(atomic-ops/make-block-new-op uid position) (atomic-ops/make-block-save-op uid string)])


;; Work            Home
;;   a               x  "at [[Work]] ((b))"
;;     b
;;     s [Status] "done"
;;   e
(def ^:private server
  (reduce (fn [db [i op]] (first (change db op (* 1000 (inc i)))))
          common-db/empty-db
          (map-indexed vector
                       (concat (map atomic-ops/make-page-new-op ["Work" "Home" "Status" "Empty"])
                               (block "a" {:page/title "Work" :relation :last} "top")
                               (block "b" {:block/uid "a" :relation :last} "deep")
                               (block "s" {:block/uid "a" :relation {:page/title "Status"}} "done")
                               (block "e" {:page/title "Work" :relation :last} "other")
                               (block "x" {:page/title "Home" :relation :last} "at [[Work]] ((b))")))))


(def ^:private uid (partial common-db/get-page-uid server))
(def ^:private work {:near (uid "Work")})


(defn- receive
  "`[parts db]` of a client after something that the server said."
  [[parts db] change]
  (let [taken (records/for-part db change)
        db    (:db-after (d/with db (records/tx db taken)))]
    [(parts/told parts db change taken) db]))


(def ^:private start
  (receive [parts/none common-db/empty-db] {:put (records/pages server) :remove []}))


(defn- with-blocks
  [client & uids]
  (let [put (mapv #(records/of server %) uids)
        db  (:db-after (d/with (second client) (records/tx (second client) {:put put :remove []})))]
    [(parts/told (first client) db {:put put :remove []} {:put put :remove []}) db]))


(defn- missing
  [[parts db] read & args]
  (parts/missing parts db read args))


(defn- answered
  [[parts db] question]
  [(parts/answered (parts/ask parts question) question) db])


(deftest with-the-pages-only
  (testing "a page is missing, unless nothing is on it"
    (is (= work (missing start :page "Work")))
    (is (nil? (missing start :page "Empty")))
    (is (nil? (missing start :page "No such page"))))
  (testing "a block is missing, whatever is asked about it"
    (doseq [read [:block :block-type :heading :path]]
      (is (= {:near "a"} (missing start read "a"))))
    (is (= {:near "a"} (missing start :siblings "a" true))))
  (testing "nothing is missing of the pages"
    (is (nil? (missing start :heading (uid "Work"))))
    (is (nil? (missing start :titles)))
    (is (nil? (missing start :shortcuts))))
  (testing "what points at a page is missing, if something does"
    (is (= {:links-to "Work"} (missing start :links-to (uid "Work"))))
    (is (nil? (missing start :links-to (uid "Home"))))
    (is (= {:property "Status"} (missing start :uses-of-property (uid "Status"))))
    (is (= {:property "Status"} (missing start :values-of "Status")))
    (is (= {:property "Status" :value "done"} (missing start :blocks-with "Status" "done")))
    (is (nil? (missing start :blocks-with "Work" "done")))))


(deftest with-the-whole-graph
  (is (nil? (parts/missing parts/none server :page ["Work"])))
  (is (nil? (parts/missing parts/none server :block ["no such block"]))))


(deftest with-some-blocks
  (testing "a block without some of what is right under it"
    (is (= {:near "a"} (missing (with-blocks start "a" "b") :block "a")))
    (is (= work (missing (with-blocks start "a" "b" "s") :page "Work"))))
  (testing "a block with all of that"
    (is (nil? (missing (with-blocks start "a" "b" "s") :block "a")))
    (is (nil? (missing (with-blocks start "a" "b" "s" "e") :page "Work"))))
  (testing "what is beside a block is what is under its parent"
    (is (= work (missing (with-blocks start "a") :siblings "a" false))))
  (testing "links to a block are known when it is here"
    (is (= {:links-to-block "b"} (missing (with-blocks start "a" "b") :links-to "b")))
    (is (nil? (missing (with-blocks start "a" "b" "x") :links-to "b")))))


(deftest own-edits-do-not-count
  (let [own     (fn [client op] (update client 1 #(first (change % op 50000))))
        around  (fn [[parts db] uid] (parts/all-missing parts db [:around uid]))
        all     (with-blocks start "a" "b" "s" "e" "x")]
    (testing "what one took away is not missing"
      (is (nil? (missing (own all (atomic-ops/make-block-remove-op "e")) :page "Work")))
      (is (nil? (missing (own all (atomic-ops/make-block-remove-op "b")) :block "b")))
      (is (nil? (missing (own all (atomic-ops/make-block-save-op "x" "")) :links-to "b"))))
    (testing "what one put in does not hide what is missing"
      (is (= work (missing (own (with-blocks start "a" "b" "s") (atomic-ops/make-block-new-op "new" {:page/title "Work" :relation :last}))
                           :page "Work"))))
    (testing "what one made is not missing"
      (let [client (own all (atomic-ops/make-block-new-op "new" {:page/title "Work" :relation :last}))]
        (is (nil? (missing client :block "new")))
        (is (= [] (around client "new")))))
    (testing "the server is asked with the name that it knows"
      (is (= {:links-to "Work"}
             (missing (own start (atomic-ops/make-page-rename-op "Work" "Job")) :links-to (uid "Work")))))))


(deftest all-that-changes-when-something-goes
  (let [around (fn [[parts db] uid] (set (parts/all-missing parts db [:around uid])))]
    (testing "is what is under it"
      (is (= #{{:near "a"}} (around (with-blocks start "a" "e" "x") "a")))
      (is (= #{{:near "a"}} (around start "a"))))
    (testing "and what names that, however deep it is"
      (is (= #{{:links-to-block "b"}} (around (with-blocks start "a" "b" "s") "a")))
      (is (= #{{:links-to "Work"} {:links-to-block "b"}} (around (with-blocks start "a" "b" "s" "e") (uid "Work")))))
    (testing "and the values of a property with its name"
      (is (= #{{:property "Status"}} (around start (uid "Status")))))
    (testing "and nothing else"
      (is (= #{} (around (with-blocks start "a" "b" "s" "e" "x") (uid "Work"))))
      (is (= #{} (around start (uid "Empty"))))
      (is (= #{} (set (parts/all-missing parts/none server [:around "a"])))))
    (testing "and what a page with its name in the title has around it"
      (let [server (reduce #(first (change %1 %2 60000)) server
                           [(atomic-ops/make-page-new-op "On [[Empty]]")
                            (atomic-ops/make-block-new-op "o" {:page/title "On [[Empty]]" :relation :last})])
            client (receive [parts/none common-db/empty-db] {:put (records/pages server) :remove []})]
        (is (= #{{:near (common-db/get-page-uid server "On [[Empty]]")}} (around client (uid "Empty"))))))))


(deftest all-that-a-read-needs
  (let [need (fn [[parts db] read] (parts/all-missing parts db read))]
    (testing "is what is missing of the answer"
      (is (= [work] (need start [:page "Work"])))
      (is (= [] (need start [:page "Empty"]))))
    (testing "or of all under a block or page, however deep, but not what names it"
      (is (= [] (need (with-blocks start "a" "e") [:page "Work"])) "as a page shows no more than this")
      (is (= [{:near "a"}] (need (with-blocks start "a" "e") [:tree (uid "Work")])))
      (is (= [] (need (with-blocks start "a" "b" "s" "e") [:tree (uid "Work")])))
      (is (= [{:near "a"}] (need start [:tree "a"]))))))


(deftest what-is-near-is-asked-once
  (let [near     (fn [[parts _]] (parts/neighbours parts (uid "Work")))
        question {:near (uid "Work") :distance 1 :order :nearest}]
    (is (= question (near start)))
    (is (nil? (near (answered start question))))
    (is (nil? (near (update start 0 parts/ask question))))
    (is (nil? (parts/neighbours parts/none (uid "Work"))) "with the whole graph")))


(deftest is-not-asked-again
  (testing "for what is not there at all"
    (is (nil? (missing (answered start {:near "gone"}) :block "gone"))))
  (testing "for the values that a property has"
    (is (nil? (missing (answered start {:property "Status" :value "x"}) :blocks-with "Status" "x")))))


(deftest is-asked-again-after-a-change
  (let [after (fn [client op] (receive client (second (change server op 50000))))]
    (testing "of how much there is"
      (is (= work (missing (after (answered start work) (atomic-ops/make-block-new-op "new" {:page/title "Work" :relation :last}))
                           :page "Work"))))
    (testing "that makes a block which was not there"
      (is (= {:near "new"} (missing (after (answered start {:near "new"}) (atomic-ops/make-block-new-op "new" {:page/title "Work" :relation :last}))
                                    :block "new"))))
    (testing "of a value that is not here"
      (is (= {:property "Status" :value "open"}
             (missing (after (answered start {:property "Status" :value "open"}) (atomic-ops/make-block-save-op "s" "open"))
                      :blocks-with "Status" "open"))))
    (testing "in the time that was asked for, and not in another"
      (let [client #(after (answered start %) (atomic-ops/make-block-save-op "e" "changed"))]
        (is (= {:edited-from 40000 :edited-before 60000}
               (missing (client {:edited-from 40000 :edited-before 60000}) :edited-between 40000 60000 [])))
        (is (nil? (missing (client {:edited-from 0 :edited-before 40000}) :edited-between 0 40000 [])))))
    (testing "that came while the answer was on its way"
      (doseq [[question op & read] [[work (atomic-ops/make-block-new-op "new" {:page/title "Work" :relation :last}) :page "Work"]
                                    [{:property "Status" :value "open"} (atomic-ops/make-block-save-op "s" "open") :blocks-with "Status" "open"]]]
        (let [[parts db] (after (update start 0 parts/ask question) op)]
          (is (= question (apply missing [(parts/answered parts question) db] read))))))
    (testing "but not when the change came along"
      (is (nil? (missing (after (with-blocks start "a" "b" "s" "e") (atomic-ops/make-block-new-op "new" {:page/title "Work" :relation :last}))
                         :page "Work"))))))
