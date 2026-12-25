(ns athens.self-hosted.op-log-test
  (:require
    [athens.self-hosted.op-log    :as op-log]
    [athens.self-hosted.save-load :as save-load]
    [clojure.test                 :refer [deftest is testing]]
    [next.jdbc                    :as jdbc])
  (:import
    (java.io
      File)))


(defn- temporary-path
  "A path at which there is no file yet."
  [suffix]
  (let [file (File/createTempFile "athens-test" suffix)]
    (.delete file)
    (.deleteOnExit file)
    (.getPath file)))


(defn- some-entries
  [n]
  (mapv (fn [i] [(random-uuid) {:n i :text "line one\nline \"two\" \u00e9 \ud83c\udfb2" :keys #{:a/b}}]) (range n)))


(defn- pairs
  [log since]
  (into [] (map (juxt :id :event)) (op-log/entries log since)))


(deftest entries-come-back-as-they-were-and-in-order
  (let [log     (op-log/open-temporary!)
        entries (some-entries 250)]
    (is (= 0 (op-log/last-seq log)))
    (is (= (range 1 251) (mapv (fn [[id event]] (op-log/append! log id event)) entries)))
    (is (= entries (pairs log 0)))
    (testing "from a point in the log"
      (let [seq (op-log/seq-of log (first (nth entries 99)))]
        (is (= 100 seq))
        (is (= (subvec entries 100) (pairs log seq)))))
    (is (= [] (pairs log (op-log/last-seq log))))
    (is (nil? (op-log/seq-of log (random-uuid))))))


(deftest log-survives-closing
  (let [path    (temporary-path ".sqlite")
        entries (some-entries 3)
        log     (op-log/open! path)]
    (op-log/append-all! log entries)
    (op-log/close! log)
    (is (= entries (pairs (op-log/open! path) 0)))))


(deftest history-cannot-be-rewritten
  (let [log        (op-log/open-temporary!)
        [[id] :as entries] (some-entries 2)]
    (op-log/append-all! log entries)
    (doseq [[what change!] {"same id again" #(op-log/append! log id {:other true})
                            "update"        #(jdbc/execute! log ["UPDATE ops SET data = '{}'"])
                            "delete"        #(jdbc/execute! log ["DELETE FROM ops"])}]
      (testing what
        (is (thrown? Exception (change!)))
        (is (= entries (pairs log 0)))))
    (testing "a batch goes in whole or not at all"
      (is (thrown? Exception (op-log/append-all! log [[(random-uuid) {}] [id {}]])))
      (is (= entries (pairs log 0))))))


(deftest saved-file-loads-into-the-same-log
  (let [source  (temporary-path ".sqlite")
        target  (temporary-path ".sqlite")
        file    (temporary-path ".edn")
        entries (some-entries 120)
        log     (op-log/open! source)]
    (op-log/append-all! log entries)
    (testing "while the log is in use"
      (is (= 120 (save-load/save! source file))))
    (is (= 120 (save-load/load! target file)))
    (is (= entries (pairs (op-log/open! target) 0)))
    (testing "an existing log is not touched, a missing one not created"
      (is (thrown? Exception (save-load/load! source file)))
      (is (thrown? Exception (save-load/save! (str source ".missing") file)))
      (is (false? (.exists (File. (str source ".missing")))))))
  (testing "files from the Fluree versions have string ids"
    (let [file (temporary-path ".edn")
          path (temporary-path ".sqlite")
          id   (random-uuid)]
      (spit file (pr-str [[(str id) {:a 1}]]))
      (save-load/load! path file)
      (is (= [[id {:a 1}]] (pairs (op-log/open! path) 0))))))
