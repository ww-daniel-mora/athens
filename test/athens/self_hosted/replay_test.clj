(ns athens.self-hosted.replay-test
  (:require
    [athens.athens-datoms                   :refer [welcome-event]]
    [athens.common-db                       :as common-db]
    [athens.common-events                   :as common-events]
    [athens.common-events.graph.atomic      :as atomic-graph-ops]
    [athens.self-hosted.fluree              :as fluree]
    [athens.self-hosted.op-log              :as op-log]
    [athens.self-hosted.op-log-test-helpers :as op-log-helpers]
    [athens.self-hosted.replay              :as replay]
    [athens.self-hosted.save-load           :as save-load]
    [athens.self-hosted.web.datascript      :as web.datascript]
    [clojure.string                         :as string]
    [clojure.test                           :refer [deftest is testing]]
    [datascript.core                        :as d])
  (:import
    (java.io
      File)
    (java.nio.file
      Files)
    (java.nio.file.attribute
      FileAttribute)))


(def ^:private welcome [[(:event/id welcome-event) welcome-event]])
(def ^:private same {:only-in-graph 0 :only-in-ledger 0})


(defn- op->pair
  [op]
  (let [event (common-events/build-atomic-event op)]
    [(:event/id event) event]))


(deftest the-ledger-holds-the-graph-that-the-events-make
  (testing "after the starting pages"
    (let [log (:connection (op-log-helpers/new-op-log))
          db  (replay/load! log welcome)]
      (is (= same (replay/differences log db)))
      (is (< 100 (count (d/datoms db :eavt))))))
  (testing "after any edits"
    (let [seed   (System/nanoTime)
          random (java.util.Random. seed)
          op-log (op-log-helpers/new-op-log)
          conn   (common-db/create-conn)
          exec!  #(:event/status (web.datascript/exec! {:conn conn} op-log (common-events/build-atomic-event %)))]
      (exec! (atomic-graph-ops/make-page-new-op "Page"))
      (let [answers (frequencies (repeatedly 400 #(exec! (op-log-helpers/random-op random @conn))))]
        (is (< 150 (:accepted answers)) (str "seed " seed answers)))
      (is (= same (replay/differences (:connection op-log) @conn)) (str "seed " seed)))))


(deftest a-difference-is-found
  (let [log (:connection (op-log-helpers/new-op-log))
        db  (replay/load! log welcome)
        uid (common-db/get-page-uid db "Welcome")]
    (is (= {:only-in-graph 1 :only-in-ledger 1}
           (replay/differences log (d/db-with db [[:db/add [:block/uid uid] :node/title "Else"]]))))))


(deftest a-saved-file-loads-into-another-ledger
  (let [file   (doto (File/createTempFile "athens-test" ".edn") .deleteOnExit)
        source (op-log-helpers/new-ledger)
        target (op-log-helpers/new-ledger)
        ;; The last one does not apply. It is history all the same.
        pairs  (conj welcome (op->pair (atomic-graph-ops/make-block-save-op "missing" "text")))
        _      (op-log/create! source #(replay/load! % pairs))]
    (is (= (count pairs) (save-load/save! source file) (save-load/load! target file :accept-misfits? true)))
    (is (= pairs (into [] (map (juxt :id :event)) (op-log/entries (op-log/open target) 0))))
    (is (thrown? Exception (save-load/load! target file)) "a log with events is not touched")
    (testing "saving a graph that is not there leaves the file alone"
      (is (thrown? Exception (save-load/save! (op-log-helpers/new-ledger) file)))
      (is (= pairs (read-string (slurp file)))))
    (testing "a short name is one, a folder is not"
      (let [folder (.getParentFile (File/createTempFile "athens-test" ".edn" (.toFile (Files/createTempDirectory "athens" (make-array FileAttribute 0)))))]
        (is (= (count pairs) (save-load/save! source (str folder "/g"))))
        (is (thrown-with-msg? Exception #"is a folder" (save-load/save! source (str folder))))))
    (testing "files from older versions have string ids"
      (spit file (pr-str (mapv #(update % 0 str) pairs)))
      (is (= (count pairs) (save-load/load! (op-log-helpers/new-ledger) file :accept-misfits? true))))))


(deftest a-file-becomes-the-graph-that-it-tells-of-or-nothing-is-written
  (let [file   (doto (File/createTempFile "athens-test" ".edn") .deleteOnExit)
        config (op-log-helpers/new-ledger)
        block  (fn [uid title] (op->pair (atomic-graph-ops/make-block-new-op uid {:page/title title :relation :first})))
        text   (fn [uid string] (op->pair (atomic-graph-ops/make-block-save-op uid string)))
        pairs  [(op->pair (atomic-graph-ops/make-page-new-op "January 02, 2022"))
                (block "b" "January 02, 2022")
                (text "b" "private words")]
        refuse (fn [pairs]
                 (spit file (pr-str (vec pairs)))
                 (let [ex (is (thrown? Exception (save-load/load! config file)))]
                   (is (nil? (op-log/open config)) "nothing is written")
                   (is (not (string/includes? (ex-message ex) "private words")))
                   (ex-message ex)))]
    (testing "the newest event first"
      (is (string/includes? (refuse (rseq pairs)) "2 of the 3 events do not fit")))
    (testing "a text on a page, which nobody would see"
      (is (string/includes? (refuse (conj pairs (text "01-02-2022" "private words"))) "number 4, ")))
    (testing "an event of several changes that does not say what they are for"
      (is (string/includes? (refuse [(op->pair {:op/type         :composite/consequence
                                                :op/atomic?      false
                                                :op/consequences [(atomic-graph-ops/make-block-save-op "b" "private words")]})])
                            "1 several-changes")))
    (testing "the file as it should be"
      (spit file (pr-str pairs))
      (is (= 3 (save-load/load! config file))))))


(deftest events-about-accounts-never-reach-fluree
  (let [file    (doto (File/createTempFile "athens-test" ".edn") .deleteOnExit)
        config  (op-log-helpers/new-ledger)
        secret  "argon2-hash"
        account [(random-uuid) {:event/type :op/atomic
                                :event/op   {:op/type :user/invite :op/atomic? true :op/args {:user/password-hash secret}}}]
        written #(pr-str (fluree/select (fluree/connect config) "SELECT ?s ?p ?o { ?s ?p ?o }"))]
    (spit file (pr-str (conj welcome account)))
    (is (= "Left out 1 events about accounts\n" (with-out-str (is (= 2 (save-load/load! config file))))))
    (is (and (string/includes? (written) "Welcome") (not (string/includes? (written) secret))))
    (is (thrown? Exception (replay/load! (:connection (op-log-helpers/new-op-log)) [account])))))


(deftest an-import-that-stopped-is-done-again
  (let [file   (doto (File/createTempFile "athens-test" ".edn") .deleteOnExit)
        config (op-log-helpers/new-ledger)]
    (is (thrown? Exception (op-log/create! config (fn [log]
                                                    (replay/load! log welcome)
                                                    (throw (Exception. "stopped"))))))
    (testing "Athens does not start a graph of its own over it"
      (is (thrown-with-msg? Exception #"load again" (op-log/create! config #(replay/load! % welcome)))))
    (spit file (pr-str (conj welcome (op->pair (atomic-graph-ops/make-page-new-op "P")))))
    (is (= 2 (save-load/load! config file)))
    (is (= 2 (op-log/last-seq (op-log/open config))))
    (testing "a file without events makes nothing"
      (spit file "[]")
      (is (thrown-with-msg? Exception #"no events" (save-load/load! (op-log-helpers/new-ledger) file))))))


(deftest a-shortcut-to-a-page-that-is-gone-is-not-moved
  (let [event  op->pair
        pairs  [(event (atomic-graph-ops/make-page-new-op "P"))
                (event (atomic-graph-ops/make-page-new-op "Q"))
                (event (atomic-graph-ops/make-shortcut-new-op "P"))
                (event (atomic-graph-ops/make-shortcut-new-op "Q"))
                (event (atomic-graph-ops/make-page-remove-op "Q"))
                (event (atomic-graph-ops/make-shortcut-move-op "Q" {:page/title "P" :relation :before}))]
        log    (:connection (op-log-helpers/new-op-log))
        db     (replay/load! log pairs)]
    (is (= ["P"] (common-db/get-sidebar-titles db)))
    (is (= same (replay/differences log db)))))
