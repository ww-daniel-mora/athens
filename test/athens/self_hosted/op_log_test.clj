(ns athens.self-hosted.op-log-test
  (:require
    [athens.self-hosted.op-log              :as op-log]
    [athens.self-hosted.op-log-test-helpers :as op-log-helpers]
    [clojure.test                           :refer [deftest is testing]]))


(def ^:private no-changes {:removed [] :added []})


(defn- some-entries
  [n]
  (mapv (fn [i] [(random-uuid) {:n i :text "line one\nline \"two\" \\ \u00e9 \ud83c\udfb2\t\u0001" :keys #{:a/b}}]) (range n)))


(defn- append-all!
  [log entries]
  (mapv (fn [[id event]] (op-log/append! log id event no-changes)) entries))


(defn- pairs
  [log since]
  (into [] (map (juxt :id :event)) (op-log/entries log since)))


(defn- new-log
  []
  (:connection (op-log-helpers/new-op-log)))


(deftest entries-come-back-as-they-were-and-in-order
  (let [log     (new-log)
        entries (some-entries 1001)]
    (is (= 0 (op-log/last-seq log) (op-log/position log)))
    (is (= (range 1 1002) (append-all! log entries)))
    (is (= entries (pairs log 0)) "more than two pages")
    (testing "from a point in the log"
      (let [seq (op-log/seq-of log (first (nth entries 500)))]
        (is (= 501 seq))
        (is (= (subvec entries 501) (pairs log seq)) "exactly one page")))
    (is (= [] (pairs log (op-log/last-seq log))))
    (is (nil? (op-log/seq-of log (random-uuid))))))


(deftest a-log-is-there-when-it-is-opened-again
  (let [config  (op-log-helpers/new-ledger)
        entries (some-entries 3)
        log     (op-log/open! config)]
    (append-all! log entries)
    (let [again (op-log/open! config)]
      (is (= entries (pairs again 0)))
      (is (= 3 (op-log/last-seq again)))
      (is (= (op-log/id log) (op-log/id again))))
    (is (not= (op-log/id log) (op-log/id (new-log))))))


(defn- conflict?
  [append]
  (try (append) false
       (catch clojure.lang.ExceptionInfo ex
         (= :op-log/conflict (:type (ex-data ex))))))


(deftest an-event-is-only-added-after-the-position-and-only-once
  (let [config        (op-log-helpers/new-ledger)
        log           (op-log/open! config)
        other         (op-log/open! config)
        [[id] :as es] (some-entries 2)]
    (append-all! log es)
    (is (conflict? #(op-log/append! log id {:other true} no-changes)) "the same id again")
    (is (conflict? #(op-log/append! other (random-uuid) {} {:removed [] :added ["<urn:x> <urn:y> 1"]}))
        "a writer that has not seen the last entry")
    (is (= es (pairs log 0)))
    (testing "after it has"
      (let [seen (atom [])]
        (op-log/follow! other #(swap! seen conj (:id %)))
        (is (= (map first es) @seen))
        (is (= 3 (op-log/append! other (random-uuid) {} no-changes)))))))
