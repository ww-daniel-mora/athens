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


(defn- with-records
  [[parts db] put]
  (let [part {:put put :remove []}
        db   (:db-after (d/with db (records/tx db part)))]
    [(parts/told parts db part part) db]))


(defn- with-blocks
  [client & uids]
  (with-records client (map #(records/of server %) uids)))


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
    (doseq [read [:block :block-type :heading :path :in-graph :breadcrumb :property-uid]]
      (is (= {:near "a"} (missing start read "a"))))
    (is (= {:near "a"} (missing start :siblings "a" true))))
  (testing "nothing is missing of the pages"
    (is (nil? (missing start :heading (uid "Work"))))
    (is (nil? (missing start :titles)))
    (is (nil? (missing start :pages-matching "o" nil)))
    (is (nil? (missing start :page-title "a")))
    (is (nil? (missing start :shortcuts))))
  (testing "what points at a page is missing, if something does"
    (is (= {:links-to "Work"} (missing start :links-to (uid "Work"))))
    (is (nil? (missing start :links-to (uid "Home"))))
    (is (= {:property "Status"} (missing start :uses-of-property (uid "Status"))))
    (is (= {:property "Status"} (missing start :values-of "Status")))
    (is (= {:property "Status"} (missing start :titles-with "Status")))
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


(deftest all-under-a-block
  (testing "is missing with the block, and while one below it lacks something"
    (is (= {:near "a"} (missing start :subtree "a")))
    (is (= {:near "a"} (missing (with-blocks start "a" "b") :subtree "a")))
    (is (nil? (missing (with-blocks start "a" "b" "s") :subtree "a")))
    (is (= {:near "a"} (missing (with-blocks start "a" "e") :subtree (uid "Work")))))
  (testing "is not missing for no uid"
    (is (nil? (missing start :subtree nil)))))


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
      (is (= #{{:links-to-block "b"}} (around (with-blocks start "a" "b" "s" "e") "a")))
      (is (= #{{:links-to "Work"} {:links-to-block "b"}} (around (with-blocks start "a" "b" "s" "e") (uid "Work")))))
    (testing "and what is beside it"
      (is (= #{work} (around (with-blocks start "a" "b" "s" "x") "a"))))
    (testing "and the values of a property with its name"
      (is (= #{{:property "Status"}} (around start (uid "Status")))))
    (testing "and nothing else"
      (is (= #{} (around (with-blocks start "a" "b" "s" "e" "x") (uid "Work"))))
      (is (= #{} (around start (uid "Empty"))))
      (is (= #{} (set (parts/all-missing parts/none server [:around "a"])))))
    (testing "or only what names it, when it gets another name"
      (is (= #{{:links-to "Work"}} (set (parts/all-missing (first start) (second start) [:renamed (uid "Work")])))))
    (testing "and what names a page with its name in the title"
      (let [server (reduce #(first (change %1 %2 60000)) server
                           [(atomic-ops/make-page-new-op "On [[Empty]]")
                            (atomic-ops/make-block-new-op "o" {:page/title "Home" :relation :last})
                            (atomic-ops/make-block-save-op "o" "[[On [[Empty]]]]")])
            client (receive [parts/none common-db/empty-db] {:put (records/pages server) :remove []})]
        (is (= #{{:links-to "On [[Empty]]"}} (disj (around client (uid "Empty")) {:links-to "Empty"})))))))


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


(defn- after
  "The client and the server after the server handled these."
  [client ops]
  (loop [client client, server server, [op & more] ops]
    (if op
      (let [[server change] (change server op 50000)]
        (recur (receive client change) server more))
      client)))


(def ^:private new-in-home (atomic-ops/make-block-new-op "new" {:page/title "Home" :relation :last}))


(deftest is-asked-again-after-a-change
  (testing "that makes a block which was not there"
    (is (= {:near "new"} (missing (after (answered start {:near "new"}) [new-in-home]) :block "new"))))
  (testing "in the time that was asked for, and not in another"
    (let [client #(after (answered start %) [(atomic-ops/make-block-save-op "e" "changed")])]
      (is (= {:near "e"} (missing (client {:edited-from 40000 :edited-before 60000}) :edited-between 40000 60000 [])))
      (is (nil? (missing (client {:edited-from 0 :edited-before 40000}) :edited-between 0 40000 [])))))
  (testing "of a value that is not here, with the block that has it"
    (let [question {:property "Status" :value "open"}]
      (is (= {:near "a"} (missing (after (answered start question) [(atomic-ops/make-block-save-op "s" "open")]) :blocks-with "Status" "open")))
      (is (nil? (missing (after (answered start question) [(atomic-ops/make-block-save-op "s" "shut")]) :blocks-with "Status" "open")))))
  (testing "but not when the change came along"
    (is (nil? (missing (after (with-blocks start "a" "b" "s" "e") [(atomic-ops/make-block-new-op "new" {:page/title "Work" :relation :last})])
                       :page "Work"))))
  (testing "nor for one that has nothing to do with it"
    (is (nil? (missing (after (answered (with-blocks start "x") {:links-to "Work"}) [new-in-home]) :links-to (uid "Work"))))))


(deftest a-count-that-is-what-it-was
  ;; One goes and another comes, and only the second is not here.
  (let [on-x    [(atomic-ops/make-block-new-op "y" {:page/title "Status" :relation :last})
                 (atomic-ops/make-block-save-op "x" "")]
        swapped (fn [string] (concat on-x [(atomic-ops/make-block-save-op "y" string)]))
        client  (fn [question] (answered (with-blocks start "a" "b" "x") question))]
    (testing "of links to a page"
      (is (= {:near "y"} (missing (after (client {:links-to "Work"}) (swapped "[[Work]]")) :links-to (uid "Work")))))
    (testing "of links to a block"
      (is (= {:near "y"} (missing (after (client {:links-to-block "b"}) (swapped "((b))")) :links-to "b"))))
    (testing "of the blocks of a page"
      ;; \"e\" goes, and \"x\" comes to a page of which nothing is here any more.
      (let [client (answered (with-blocks start "e") work)]
        (is (= {:near "x"}
               (missing (after client [(atomic-ops/make-block-move-op "a" {:page/title "Home" :relation :last})
                                       (atomic-ops/make-block-remove-op "e")
                                       (atomic-ops/make-block-move-op "x" {:page/title "Work" :relation :last})])
                        :page "Work")))))
    (testing "while the answer is on its way"
      (let [[parts db] (after (update (with-blocks start "a" "b" "x") 0 parts/ask {:links-to "Work"}) (swapped "[[Work]]"))]
        (is (= {:near "y"} (missing [(parts/answered parts {:links-to "Work"}) db] :links-to (uid "Work"))))))
    (testing "until what came was asked for too"
      (let [client (answered (after (client {:links-to "Work"}) (swapped "[[Work]]")) {:near "y"})]
        (is (nil? (missing client :links-to (uid "Work"))))))))


(deftest what-goes-only-from-here
  ;; \"b\" links to a page, and goes with \"a\" to where nothing is here. Nothing is said of it.
  (let [server (reduce #(first (change %1 %2 40000)) server
                       (cons (atomic-ops/make-block-save-op "b" "[[Empty]]")
                             (block "f" {:block/uid "e" :relation :last} "not here")))
        client (with-records start (map #(records/of server %) ["a" "b" (uid "Empty")]))
        [_ op] (change server (atomic-ops/make-block-move-op "a" {:block/uid "f" :relation :last}) 50000)]
    (is (nil? (missing client :links-to (uid "Empty"))))
    (is (= {:near "b"} (missing (receive (answered client {:links-to "Empty"}) op) :links-to (uid "Empty"))))))


(deftest many-that-came-are-asked-for-as-one
  (let [ops (mapcat #(block (str "n" %) {:page/title "Status" :relation :last} "[[Work]]") (range 25))]
    (is (= {:links-to "Work"} (missing (after (answered (with-blocks start "x") {:links-to "Work"}) ops) :links-to (uid "Work"))))))


(deftest a-title-that-another-page-has-now
  (let [client (after (answered (with-blocks start "x") {:links-to "Work"})
                      [(atomic-ops/make-page-rename-op "Work" "Job")
                       (atomic-ops/make-page-new-op "Work")
                       (atomic-ops/make-block-new-op "y" {:page/title "Status" :relation :last})
                       (atomic-ops/make-block-save-op "y" "[[Work]]")])
        uid    (common-db/get-page-uid (second client) "Work")]
    (is (= {:links-to "Work"} (missing client :links-to uid)))))


(deftest what-the-server-took-away
  (let [client (after (with-blocks start "e") [(atomic-ops/make-block-remove-op "x")])]
    (is (nil? (missing client :heading "x")) "is not asked for")
    (is (= {:near "x"} (missing [(parts/none-answered (first client)) (second client)] :heading "x"))
        "unless something was missed")))


(deftest a-page-that-has-nothing-on-it
  (let [empty   (uid "Empty")
        whole?  (fn [[parts _]] (map #(parts/whole? parts %) [empty (uid "Work")]))
        [_ new] (change server (atomic-ops/make-block-new-op "new" {:page/title "Empty" :relation :last}) 50000)
        taken   #(map :block/uid (filter :block/uid (:put (records/for-part (second start) new %))))]
    (is (= [true false] (whole? start)) "is here as a whole")
    (is (= [true true] (whole? (with-blocks start "a" "e"))))
    (testing "so a new block on it belongs here"
      (is (= ["new"] (taken (partial parts/whole? (first start)))))
      (is (= [] (taken (constantly false)))))))
