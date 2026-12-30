(ns athens.self-hosted.components.graphs-test
  (:require
    [athens.common-db                       :as common-db]
    [athens.common-events                   :as common-events]
    [athens.common-events.graph.atomic      :as atomic-graph-ops]
    [athens.features.meaning.core           :as meaning]
    [athens.self-hosted.components.config   :as config]
    [athens.self-hosted.components.graphs   :as graphs]
    [athens.self-hosted.components.metrics  :as metrics]
    [athens.self-hosted.fluree              :as fluree]
    [athens.self-hosted.op-log              :as op-log]
    [athens.self-hosted.op-log-test-helpers :as op-log-helpers]
    [athens.self-hosted.web.assets          :as web.assets]
    [athens.self-hosted.web.datascript      :as web.datascript]
    [athens.self-hosted.web.persistence     :as persistence]
    [clojure.java.io                        :as io]
    [clojure.string                         :as string]
    [clojure.test                           :refer [deftest is testing]]
    [com.stuartsierra.component             :as component]
    [iapetos.core                           :as prometheus])
  (:import
    (java.nio.file
      Files)
    (java.nio.file.attribute
      FileAttribute)))


(defn- with-graphs
  "Calls `f` with the started graphs of an installation and its started metrics. They
  start as in `athens.self-hosted.core`, with a real `Configuration`, on the ledger and
  the folder of the test."
  [fluree folder f & [other-settings]]
  (let [system (component/start
                 (component/system-map
                   :config  (assoc (config/new-config)
                                   :config (merge {:fluree fluree :datascript {:persist-base-path folder}} other-settings))
                   :metrics (metrics/new-metrics)
                   :graphs  (component/using (graphs/new-graphs) [:config :metrics])))]
    (try
      (f (:graphs system) (:metrics system))
      (finally (component/stop system)))))


(defn- temporary-folder
  []
  (str (Files/createTempDirectory "athens-graphs" (make-array FileAttribute 0)) "/persist"))


(defn- write-page!
  [{:keys [datascript op-log]} title]
  (:event/status (web.datascript/exec! datascript op-log
                                       (common-events/build-atomic-event (atomic-graph-ops/make-page-new-op title)))))


(defn- pages
  "Those of the pages of the test that the graph has."
  [{:keys [datascript]}]
  (filterv #(common-db/get-page-uid @(:conn datascript) %) ["Of the first" "Of one" "Of two"]))


(deftest graphs-share-nothing
  (let [fluree  (op-log-helpers/new-ledger)
        folder  (temporary-folder)
        ledger  #(str (:ledger fluree) "-graph-" %)
        all     (fn [graphs]
                  [(:first-graph graphs)
                   (graphs/open! graphs "one" (ledger "one") identity)
                   (graphs/open! graphs "two" (ledger "two") identity)])
        each-its-own (mapv #(vector %) ["Of the first" "Of one" "Of two"])]
    (with-graphs fluree folder
      (fn [graphs _]
        (testing "each is kept in its own ledger, the first one in that of the configuration"
          (is (= [(:ledger fluree) (ledger "one") (ledger "two")]
                 (map #(get-in % [:op-log :connection :ledger]) (all graphs)))))
        (testing "what is written in one is not in the others, also when they are written to later"
          (is (= [:accepted :accepted :accepted]
                 (map write-page! (all graphs) ["Of the first" "Of one" "Of two"])))
          (is (= each-its-own (map pages (all graphs)))))))
    (testing "nor after a restart"
      (with-graphs fluree folder
        (fn [graphs _]
          (is (= each-its-own (map pages (all graphs)))))))))


(deftest in-memory-every-graph-is-new-at-each-start
  (let [fluree (op-log-helpers/new-ledger)
        ledgers (fn []
                  (with-graphs fluree nil
                    (fn [graphs _]
                      (mapv #(get-in % [:op-log :connection :ledger])
                            [(:first-graph graphs)
                             (graphs/open! graphs "one" (str (:ledger fluree) "-graph-one") identity)]))
                    {:in-memory? true}))
        used    (into (ledgers) (ledgers))]
    (is (= 4 (count (distinct used))))
    (is (not-any? #{(:ledger fluree) (str (:ledger fluree) "-graph-one")} used))))


(deftest each-graph-has-a-folder-for-its-snapshots
  (let [fluree    (op-log-helpers/new-ledger)
        folder    (temporary-folder)
        one-of    #(graphs/open! % "one" (str (:ledger fluree) "-graph-one") identity)
        snapshots (fn []
                    (for [path [folder (str folder "/graph-one")]]
                      (into #{} (comp (filter #(.isFile ^java.io.File %)) (map #(.getName ^java.io.File %)))
                            (.listFiles (io/file path)))))
        of-log?   (fn [graph names]
                    (and (= 1 (count names))
                         (string/starts-with? (first names) (str (op-log/id (get-in graph [:op-log :connection]))))))]
    (with-redefs [persistence/frequency 3]
      (with-graphs fluree folder
        (fn [graphs _]
          (let [parts [(:first-graph graphs) (one-of graphs)]]
            (testing "with only its own in it, whichever was written to last"
              (doseq [order [parts (reverse parts)]
                      graph order
                      _     (range 3)]
                (is (= :accepted (write-page! graph (str "Page " (random-uuid))))))
              (is (every? true? (map of-log? parts (snapshots)))))))))
    (testing "also those that are made when it opens"
      (run! io/delete-file (filter #(.isFile ^java.io.File %) (file-seq (io/file folder))))
      (with-redefs [persistence/frequency 0]
        (with-graphs fluree folder
          (fn [graphs _]
            (is (every? true? (map of-log? [(:first-graph graphs) (one-of graphs)] (snapshots))))))))))


(deftest a-graph-that-cannot-be-used-is-stopped-and-opens-at-the-next-try
  (let [fluree  (op-log-helpers/new-ledger)
        ledger  (str (:ledger fluree) "-graph-one")
        stop!   meaning/stop!
        stopped (atom [])
        parts   (atom nil)]
    (with-graphs fluree nil
      (fn [graphs _]
        (with-redefs [meaning/stop! (fn [search] (swap! stopped conj search) (stop! search))]
          (is (thrown-with-msg? Exception #"no use"
                (graphs/open! graphs "one" ledger (fn [given] (reset! parts given) (throw (Exception. "no use"))))))
          (is (= [(get-in @parts [:meaning :meaning])] @stopped)))
        (is (= :accepted (write-page! (graphs/open! graphs "one" ledger identity) "Of one"))))
      ;; Nothing answers there. The search is on all the same.
      {:embeddings {:url "http://127.0.0.1:9/v1" :model "m"}})))


(deftest a-ledger-is-open-for-one-graph-only
  (let [fluree (op-log-helpers/new-ledger)
        other  (str (:ledger fluree) "-graph-one")
        why    (fn [open] (try (open) nil (catch Exception ex (:type (ex-data ex)))))]
    (with-graphs fluree nil
      (fn [graphs _]
        (graphs/open! graphs "one" other identity)
        (testing "not for a second one, whether it is that of the first graph or another"
          (is (= :graphs/ledger-in-use (why #(graphs/open! graphs "two" (:ledger fluree) identity))))
          (is (= :graphs/ledger-in-use (why #(graphs/open! graphs "two" other identity)))))
        (testing "and the graph that has it stays open"
          (is (= other (get-in (graphs/open! graphs "one" other identity) [:op-log :connection :ledger]))))))))


(deftest opening-a-graph-keeps-the-counts-of-the-installation
  (let [fluree (op-log-helpers/new-ledger)]
    (with-graphs fluree nil
      (fn [graphs {:keys [registry]}]
        (let [datoms #(prometheus/value registry :athens/datascript-conn-datoms)
              before (datoms)]
          (graphs/open! graphs "one" (str (:ledger fluree) "-graph-one") identity)
          (is (< before (datoms))))))))


(deftest what-is-started-stays-as-it-is-when-it-is-started-again
  (testing "the configuration"
    (let [changed (assoc-in (component/start (config/new-config)) [:config :fluree :ledger] "another")]
      (is (= changed (component/start changed)))))
  (testing "the metrics"
    (let [started (component/start (metrics/new-metrics))]
      (is (identical? (:registry started) (:registry (component/start started))))
      (component/stop started))))


(defn- files-under
  [folder]
  (filterv #(.isFile ^java.io.File %) (file-seq (io/file folder))))


(defn- with-files
  [folder]
  {:assets {:backend :disk :disk {:base-path (str folder "-assets/")}}})


(deftest each-graph-has-its-own-files
  (let [fluree (op-log-helpers/new-ledger)
        folder (temporary-folder)]
    (with-graphs fluree folder
      (fn [graphs _]
        (let [[first-one one two] (map :files [(:first-graph graphs)
                                               (graphs/open! graphs "one" (str (:ledger fluree) "-graph-one") identity)
                                               (graphs/open! graphs "two" (str (:ledger fluree) "-graph-two") identity)])
              hash (web.assets/store! one (.getBytes "a picture"))]
          (is (= [false true false] (map #(web.assets/exists? % hash) [first-one one two])))
          (is (= [nil nil] (map #(web.assets/fetch % hash) [first-one two])))
          (is (= "a picture" (slurp (:stream (web.assets/fetch one hash)))))))
      (with-files folder))))


(deftest erasing-a-graph
  (let [fluree   (op-log-helpers/new-ledger)
        folder   (temporary-folder)
        ledger   #(str (:ledger fluree) "-graph-" %)
        there?   (fn [ledger] (fluree/ledger? (fluree/connect (assoc fluree :ledger ledger))))
        error    (fn [f] (try (f) nil (catch Exception ex (:type (ex-data ex)))))
        settings (assoc (with-files folder) :embeddings {:url "http://127.0.0.1:9/v1" :model "m"})]
    (with-redefs [persistence/frequency 0]
      (with-graphs fluree folder
        (fn [graphs _]
          (let [one   (graphs/open! graphs "one" (ledger "one") identity)
                two   (graphs/open! graphs "two" (ledger "two") identity)
                all   [(:first-graph graphs) one two]
                kept  #(count (files-under %))
                own   (fn [graph] [(kept (str folder "/graph-" graph)) (kept (str folder "-assets/graph-" graph))])]
            (is (= [:accepted :accepted :accepted] (map write-page! all ["Of the first" "Of one" "Of two"])))
            (doseq [{:keys [files]} all]
              (web.assets/store! files (.getBytes "a picture")))
            ;; As the search by meaning makes it, which has no service here.
            (fluree/create-ledger! (fluree/connect (assoc fluree :ledger (str (ledger "one") "-meaning"))))
            (is (= [[1 1] [1 1]] (map own ["one" "two"])))
            (testing "deletes its log, its vectors, its snapshots and its files"
              (graphs/erase! graphs "one" (ledger "one"))
              (is (= [false false] (map there? [(ledger "one") (str (ledger "one") "-meaning")])))
              (is (= [0 0] (own "one"))))
            (testing "leaves the other graphs as they are, also the first"
              (is (= [1 1] (own "two")))
              (is (= [["Of the first"] ["Of two"]] (map pages [(:first-graph graphs) two])))
              (is (= [:accepted :accepted] (map write-page! [(:first-graph graphs) two] ["Of one" "Of one"])))
              (is (= 1 (count (filter #(= (str folder "/") (str (.getParent ^java.io.File %) "/")) (files-under folder))))))
            (testing "ends what still has it: nothing is written, and it does not open again"
              (is (= :fluree/unanswered (error #(write-page! one "Late"))))
              (is (= [0 0] (own "one")))
              (is (= :graphs/erased (error #(graphs/open! graphs "one" (ledger "one") identity))))
              (is (not (there? (ledger "one")))))
            (testing "can be done again"
              (is (nil? (graphs/erase! graphs "one" (ledger "one")))))
            (testing "is never for the first graph"
              (is (= :graphs/first (error #(graphs/erase! graphs "first" (:ledger fluree)))))
              (is (= :graphs/first (error #(graphs/erase! graphs "three" nil))))
              (is (there? (:ledger fluree))))))
        settings)
      (testing "does the rest of one that was not finished, after a restart, without opening it"
        (with-graphs fluree folder
          (fn [graphs _]
            (with-redefs [fluree/drop-ledger! (fn [_] (throw (ex-info "Fluree did not answer" {:type :fluree/unanswered})))]
              (is (= :fluree/unanswered (error #(graphs/erase! graphs "two" (ledger "two"))))))
            (is (there? (ledger "two")))
            (graphs/erase! graphs "two" (ledger "two"))
            (is (not (there? (ledger "two"))))
            (is (= [] (files-under (str folder "/graph-two")) (files-under (str folder "-assets/graph-two")))))
          settings)))))


(deftest a-graph-that-is-erased-no-longer-counts
  (let [fluree (op-log-helpers/new-ledger)
        ledger (str (:ledger fluree) "-graph-one")]
    (with-graphs fluree nil
      (fn [graphs {:keys [registry]}]
        (let [datoms #(prometheus/value registry :athens/datascript-conn-datoms)
              before (datoms)]
          (graphs/open! graphs "one" ledger identity)
          (graphs/erase! graphs "one" ledger)
          (is (= before (datoms))))))))
