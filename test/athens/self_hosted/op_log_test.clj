(ns athens.self-hosted.op-log-test
  (:require
    [athens.self-hosted.fluree              :as fluree]
    [athens.self-hosted.op-log              :as op-log]
    [athens.self-hosted.op-log-test-helpers :as op-log-helpers]
    [clojure.test                           :refer [deftest is testing]]
    [org.httpkit.server                     :as http])
  (:import
    (java.net
      ServerSocket)
    (java.time
      Duration)))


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
        _       (is (nil? (op-log/open config)))
        log     (op-log/create! config #(append-all! % entries))]
    (let [again (op-log/open config)]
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
        log           (op-log/create! config (constantly nil))
        other         (op-log/open config)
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


(deftest a-ledger-of-another-version-can-be-read-and-not-gone-on-with
  (let [config  (op-log-helpers/new-ledger)
        entries (some-entries 2)
        log     (op-log/create! config #(append-all! % entries))]
    (is (= (op-log/id log) (op-log/id (op-log/check-format (op-log/open config)))))
    (fluree/update! log "DELETE { ?log <urn:athens-log:format> ?format } WHERE { ?log <urn:athens-log:format> ?format }")
    (is (= entries (pairs (op-log/open config) 0)))
    (is (thrown-with-msg? Exception #"format 1.*athens-cli save and load" (op-log/check-format (op-log/open config))))))


(deftest a-log-that-was-not-filled-to-the-end-is-not-there
  (let [config  (op-log-helpers/new-ledger)
        entries (some-entries 3)]
    (is (thrown? Exception (op-log/create! config (fn [log]
                                                    (append-all! log entries)
                                                    (throw (Exception. "stopped"))))))
    (is (nil? (op-log/open config)))
    (is (thrown? Exception (op-log/create! config (constantly nil))) "nor is it taken for an empty ledger")
    (testing "and is made anew once it is dropped"
      (op-log/drop-unfinished! config)
      (op-log/create! config #(append-all! % (take 1 entries)))
      (is (= (take 1 entries) (pairs (op-log/open config) 0))))
    (testing "but one that is complete is left alone"
      (op-log/drop-unfinished! config)
      (is (thrown? Exception (op-log/create! config (constantly nil))))
      (is (= (take 1 entries) (pairs (op-log/open config) 0))))))


(deftest any-text-comes-back-as-it-was
  (let [seed    (System/nanoTime)
        random  (java.util.Random. seed)
        parts   ["\\" "\\" "u" "U" "0" "2" "7" "5" "c" "C" "x" "\"" "'" "\n" " " "\ud83c\udfb2" "\\u0027" "\\u0041" "\\U00000041"]
        text    #(apply str (repeatedly (.nextInt random 14) (fn [] (nth parts (.nextInt random (count parts))))))
        entries (vec (repeatedly 200 #(vector (random-uuid) {:text (text)})))
        log     (new-log)]
    (append-all! log entries)
    (is (= entries (pairs log 0)) (str "seed " seed))))


(deftest half-a-character-is-refused
  (is (thrown? Exception (op-log/append! (new-log) (random-uuid) {:text "x\ud83d"} no-changes))))


(deftest a-ledger-can-have-any-name-and-the-address-a-slash
  (let [config (-> (op-log-helpers/new-ledger) (update :ledger str " a") (update :url str "/"))]
    (op-log/create! config (constantly nil))
    (is (= 0 (op-log/last-seq (op-log/open config))))))


(deftest a-token-from-a-file-is-used-and-never-shown
  (testing "with the line end of the file"
    (is (= "secret" (:token (fluree/connect {:url "http://f" :ledger "l" :token "secret\n"})))))
  (testing "or refused without quoting it"
    (is (= "The token for Fluree is not one line of plain letters"
           (try (fluree/connect {:url "http://f" :ledger "l" :token "sec\nret"})
                (catch Exception ex (ex-message ex)))))))


(deftest an-answer-that-stops-halfway-is-none
  (with-open [server (ServerSocket. 0)]
    (let [half       (future
                       (with-open [socket (.accept server)]
                         (.read (.getInputStream socket) (byte-array 65536))
                         (doto (.getOutputStream socket)
                           (.write (.getBytes "HTTP/1.1 200 OK\r\nContent-Length: 5000\r\n\r\n{\"res"))
                           .flush)
                         (Thread/sleep 5000)))
          connection (fluree/connect {:url (str "http://localhost:" (.getLocalPort server)) :ledger "l"})]
      (with-redefs [fluree/answer-timeout (Duration/ofMillis 300)]
        (is (= :fluree/unanswered
               (deref (future (try (fluree/select connection "") (catch Exception ex (:type (ex-data ex))))) 4000 :hangs))))
      (future-cancel half))))


(deftest only-too-large-means-no
  (let [answer     (atom nil)
        server     (http/run-server (fn [_] @answer) {:port 0 :legacy-return-value? false})
        connection (fluree/connect {:url (str "http://localhost:" (http/server-port server)) :ledger "l"})
        type-of    (fn [f response]
                     (reset! answer response)
                     (try (f connection "") (catch Exception ex (:type (ex-data ex)))))]
    (try
      (is (= :fluree/too-large (type-of fluree/update! {:status 413})))
      (testing "a disk that Fluree cannot write to is a 400"
        (is (= #{:fluree/unanswered} (set (map #(type-of fluree/update! {:status %}) [400 401 404 429 500 502 503 504])))))
      (testing "an answer that is not one says nothing about an edit that was sent before"
        (is (= #{:fluree/unanswered} (set (map #(type-of fluree/select %)
                                               [{:status 400} {:status 413} {:status 503}
                                                {:status 200 :body "<html>maintenance</html>"}])))))
      (finally (http/server-stop! server)))))
