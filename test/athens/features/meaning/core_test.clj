(ns athens.features.meaning.core-test
  "Needs a Fluree server, like the tests of the op log."
  (:require
    [athens.common-db                      :as common-db]
    [athens.common-events                  :as common-events]
    [athens.common-events.graph.atomic     :as atomic-ops]
    [athens.common-events.resolver.atomic  :as resolver]
    [athens.features.meaning.core          :as meaning]
    [athens.self-hosted.components.metrics :as metrics]
    [athens.self-hosted.fluree             :as fluree]
    [athens.self-hosted.op-log-test-helpers :as helpers]
    [clojure.data.json                     :as json]
    [clojure.string                        :as string]
    [clojure.test                          :refer [deftest is testing use-fixtures]]
    [clojure.tools.logging                 :as log]
    [clojure.tools.logging.test            :as log.test]
    [datascript.core                       :as d]
    [org.httpkit.server                    :as http])
  (:import
    (clojure.lang
      ExceptionInfo
      IDeref)
    (java.io
      Closeable)))


(def ^:private topics
  "Stands in for a model: words of one topic mean the same."
  [["boiler" "heating"] ["tomatoes" "vegetables"] ["asleep" "insomnia"]])


(defn- numbers
  [text dimensions]
  (let [text (string/lower-case text)]
    ;; Not of length 1, as from some services.
    (vec (take dimensions (concat (when (string/includes? text "nothing") (repeat 0.0))  (for [words topics] (if (some #(string/includes? text %) words) 3.0 0.0))
                                  [1.0]
                                  (repeat 0.0))))))


(def ^:private asked (atom []))
(def ^:private mood (atom nil))


(defn- embeddings
  [request]
  (let [{:keys [input dimensions] :as body} (json/read-str (slurp (:body request)) :key-fn keyword)]
    (swap! asked conj body)
    (cond
      (= :away @mood)                              {:status 503}
      (= :no-key @mood)                            {:status 401}
      (some #(string/includes? % "crash") input)   {:status 500}
      (some #(string/includes? % "poison") input) {:status 400}
      ;; Backwards: the index counts, not the place.
      :else {:status 200
             :body   (json/write-str {:data (reverse (map-indexed (fn [i text] {:index i :embedding (numbers text (if (= :short @mood) 3 (or dimensions 5)))}) input))})})))


(def ^:private url (atom nil))


(use-fixtures :each
  (fn [test]
    (reset! asked [])
    (reset! mood nil)
    (let [server (http/run-server embeddings {:port 0 :legacy-return-value? false :ip "127.0.0.1"})]
      (reset! url (str "http://127.0.0.1:" (http/server-port server) "/v1"))
      (try
        (test)
        (finally @(http/server-stop! server {:timeout 0}))))))


(defn- change!
  [conn & ops]
  (doseq [op (flatten ops)]
    (d/reset-conn! conn (:db (resolver/apply-event @conn (common-events/build-atomic-event op))))))


(defn- block
  [uid page string]
  [(atomic-ops/make-block-new-op uid {:page/title page :relation :last}) (atomic-ops/make-block-save-op uid string)])


(defn- house
  "A graph with three blocks."
  []
  (doto (common-db/create-conn)
    (change! (atomic-ops/make-page-new-op "House")
             (block "boiler-uid" "House" "The boiler man comes on Thursday")
             (block "garden/1 ü" "House" "Water the tomatoes")
             (block "sleep-uid" "House" "Not asleep before 4"))))


(defn- settings
  [& [more]]
  (merge {:url @url :model "small" :dimensions 5 :min-score 0.5 :pause-ms 20} more))


(defn- eventually
  "What `(f)` gives once `(done? it)`, or after 10 seconds."
  [f done?]
  (loop [left 200]
    (let [it (f)]
      (if (or (done? it) (zero? left))
        it
        (do (Thread/sleep 50) (recur (dec left)))))))


(defn- found
  "The uids that are found once there are `n` of them."
  ([meaning text] (found meaning text 1))
  ([meaning text n]
   (eventually #(try (mapv first (meaning/like meaning text 2000)) (catch ExceptionInfo _ []))
               #(= n (count %)))))


(defn- failure
  "The type of what is thrown instead of an answer, once it is `type`."
  [meaning type]
  (eventually #(try (meaning/like meaning "heating" 10) nil (catch ExceptionInfo ex (:type (ex-data ex))))
              #{type}))


(defn- following
  "What `follow!` gives, as something that `with-open` stops."
  ^Closeable [settings ledger conn]
  (let [meaning (meaning/follow! settings ledger conn)]
    (reify
      IDeref
      (deref [_] meaning)


      Closeable

      (close [_] (meaning/stop! meaning)))))


(deftest without-a-service
  (testing "nothing is followed when there is no address"
    (is (nil? (meaning/follow! {:url "" :model "small"} (helpers/new-ledger) (house))))))


(deftest finding
  (let [conn (house)]
    (with-open [m (following (settings {:text-prefix "passage: " :query-prefix "query: "}) (helpers/new-ledger) conn)]
      (testing "gives the blocks that mean the same, with other words"
        (is (= ["boiler-uid"] (found @m "heating repair")))
        (is (= ["garden/1 ü"] (found @m "vegetables"))))

      (testing "gives the closest first, with a score of at most 1"
        (change! conn (block "both" "House" "boiler and tomatoes"))
        (is (= ["boiler-uid" "both"] (found @m "heating" 2)))
        (let [[[_ first-score] [_ second-score]] (meaning/like @m "heating" 10)]
          (is (< 0.99 first-score 1.0001))
          (is (< 0.72 second-score 0.73))))

      (testing "asks the service only once for the same question"
        (dotimes [_ 3] (meaning/like @m "a warm house" 1))
        (is (= 1 (count (filter #{"query: a warm house"} (mapcat :input @asked))))))

      (testing "gives no more than were asked for"
        (is (= ["boiler-uid"] (map first (meaning/like @m "heating" 1)))))

      (testing "leaves out what is not close enough"
        (is (= [] (meaning/like @m "chess" 10))))

      (testing "asks the service with the model, the dimensions and the prefixes"
        (let [inputs (mapcat :input @asked)]
          (is (every? #(= ["small" 5] ((juxt :model :dimensions) %)) @asked))
          (is (some #{"query: heating repair"} inputs))
          (is (some #{"passage: House: Water the tomatoes"} inputs)))))))


(deftest comparing-names-and-texts
  (with-open [m (following (settings {:text-prefix "passage: " :query-prefix "query: "}) (helpers/new-ledger) (house))]
    (eventually #(count @asked) #(<= 1 %))
    (let [rounded (fn [rows] (mapv (fn [row] (mapv #(/ (Math/round (* 100.0 %)) 100.0) row)) rows))]
      (testing "gives a score for each name, for each text, both in order"
        (is (= [[1.0 0.32 0.32] [0.32 1.0 0.32] [0.32 0.32 1.0]]
               (mapv (partial mapv #(if (< 0.09 % 0.11) 0.32 %))
                     (rounded (meaning/alike @m ["Boiler" "Tomatoes" "Chess"] ["heating" "vegetables" "a game"]))))))

      (testing "sends only names that the call before did not have"
        (reset! asked [])
        (meaning/alike @m ["Boiler" "Insomnia"] ["asleep"])
        (is (= ["passage: Insomnia" "query: asleep"] (mapcat :input @asked))))

      (testing "gives -1 for a name that the service cannot take"
        (is (= [[-1.0 1.0]] (rounded (meaning/alike @m ["poison" "Boiler"] ["heating"])))))

      (testing "asks nothing when there are no names or no texts"
        (reset! asked [])
        (is (= [[]] (meaning/alike @m [] ["heating"])))
        (is (= [] (meaning/alike @m ["Boiler"] [])))
        (is (= [] (mapcat :input @asked))))

      (testing "sends at most 32 texts at once"
        (reset! asked [])
        (is (= 70 (count (meaning/alike @m (map #(str "n" %) (range 70)) (map #(str "t" %) (range 70))))))
        (is (= 32 (apply max (map (comp count :input) @asked)))))

      (testing "throws when the service does not answer"
        (reset! mood :away)
        (is (= :ai-service/unanswered (try (meaning/alike @m ["Boiler"] ["heating"]) (catch ExceptionInfo ex (:type (ex-data ex))))))))))


(deftest changes-of-the-graph
  (let [conn (house)]
    (with-open [m (following (settings) (helpers/new-ledger) conn)]
      (is (= ["boiler-uid"] (found @m "heating")))

      (testing "a changed block is found by what it says now"
        (change! conn (atomic-ops/make-block-save-op "boiler-uid" "Not asleep either"))
        (is (= #{"boiler-uid" "sleep-uid"} (set (found @m "insomnia" 2))))
        (is (= [] (meaning/like @m "heating" 10))))

      (testing "a removed block is found no more"
        (change! conn (atomic-ops/make-block-remove-op "sleep-uid"))
        (is (= ["boiler-uid"] (found @m "insomnia" 1))))

      (testing "a block that comes back is found again"
        (change! conn (block "sleep-uid" "House" "Not asleep before 4"))
        (is (= 2 (count (found @m "insomnia" 2)))))

      (testing "only the blocks that changed go to the service"
        (reset! asked [])
        (change! conn (block "new" "House" "More vegetables"))
        (is (= 2 (count (found @m "tomatoes" 2))))
        (is (= ["House: More vegetables"] (remove #{"tomatoes"} (mapcat :input @asked)))))

      (testing "a title counts for all blocks of its page"
        (change! conn (atomic-ops/make-page-rename-op "House" "Heating"))
        (is (= #{"boiler-uid" "garden/1 ü" "new" "sleep-uid"} (set (found @m "boiler" 4))))))))


(deftest many-blocks
  (let [conn (house)]
    (change! conn (for [i (range 70)] (block (str "b" i) "House" (str "boiler " i))))
    (with-open [m (following (settings) (helpers/new-ledger) conn)]
      (is (= 71 (count (found @m "heating" 71))))
      (testing "at most 32 texts go to the service at once"
        (is (= 32 (apply max (map (comp count :input) @asked))))))))


(deftest more-blocks-than-are-sent-in-one-go
  (let [conn (house)]
    (d/transact! conn (for [i (range 1000)]
                        {:block/uid (str "m" i) :block/string (str "boiler " i) :block/_children [:node/title "House"]}))
    (with-open [m (following (settings) (helpers/new-ledger) conn)]
      (testing "are all found, without another edit"
        (is (= 1001 (count (found @m "heating" 1001))))))))


(deftest the-metric
  (testing "says how many blocks still have to be looked at, also while the service is away"
    (let [said (atom [])]
      (with-redefs [metrics/gauge-set! (fn [metric n] (swap! said conj [metric n]))]
        (reset! mood :away)
        (with-open [_ (following (settings) (helpers/new-ledger) (house))]
          (is (= [:athens/meaning-blocks-waiting 3] (first (eventually #(deref said) seq))))
          (reset! mood nil)
          (is (= [:athens/meaning-blocks-waiting 0] (peek (eventually #(deref said) (comp zero? second peek))))))))))


(deftest starting-again
  (let [conn   (house)
        ledger (helpers/new-ledger)]
    (with-open [m (following (settings) ledger conn)]
      (is (= ["sleep-uid"] (found @m "insomnia"))))
    (reset! asked [])
    (change! conn (block "late" "House" "boiler again"))

    (testing "goes on where it was: only what changed meanwhile goes to the service"
      (with-open [m (following (settings) ledger conn)]
        (is (= 2 (count (found @m "heating" 2))))
        (is (= ["House: boiler again"] (remove #{"heating"} (mapcat :input @asked))))))

    (testing "makes all vectors again when the model, the dimensions or the prefix is another"
      (doseq [other [{:model "large"} {:model "large" :dimensions 4} {:model "large" :dimensions 4 :text-prefix "p: "}]]
        (reset! asked [])
        (with-open [m (following (settings other) ledger conn)]
          (is (= 2 (count (found @m "heating" 2))))
          (is (= 4 (count (distinct (remove #{"heating"} (mapcat :input @asked)))))))))

    (testing "nothing is followed after a stop"
      (reset! asked [])
      (change! conn (block "later" "House" "boiler"))
      (Thread/sleep 300)
      (is (= [] @asked)))))


(deftest when-things-go-wrong
  (testing "a stop ends the waiting for a service that is away"
    (reset! mood :away)
    (with-open [m (following (settings) (helpers/new-ledger) (house))]
      (is (= :ai-service/unanswered (failure @m :ai-service/unanswered)))
      (eventually #(count @asked) #(< 2 %)))
    (reset! asked [])
    (Thread/sleep 500)
    (is (= [] @asked))
    (reset! mood nil))

  (testing "a service that was away is asked again"
    (reset! mood :away)
    (with-open [m (following (settings) (helpers/new-ledger) (house))]
      (is (= :ai-service/unanswered (failure @m :ai-service/unanswered)))
      (reset! mood nil)
      (is (= ["boiler-uid"] (found @m "heating")))))

  (testing "so is one that refused everything, as with a wrong key"
    (reset! mood :no-key)
    (with-open [m (following (settings) (helpers/new-ledger) (house))]
      (is (= :ai-service/refused (failure @m :ai-service/refused)))
      (reset! mood nil)
      (is (= ["boiler-uid"] (found @m "heating")))))

  (testing "a text that the service refuses does not keep others from being found, and is not sent over and over"
    (let [conn (house)]
      (change! conn (block "bad" "House" "boiler poison"))
      (with-open [m (following (settings) (helpers/new-ledger) conn)]
        (is (= ["boiler-uid"] (found @m "heating")))
        (reset! asked [])
        (change! conn (block "good" "House" "boiler two"))
        (is (= 2 (count (found @m "heating" 2))))
        (is (not-any? #(string/includes? % "poison") (mapcat :input @asked))))))

  (testing "a service that gives other dimensions than asked for makes nothing"
    (reset! mood :short)
    (with-open [m (following (settings) (helpers/new-ledger) (house))]
      (is (= :meaning/other-dimensions (failure @m :meaning/other-dimensions))))
    (reset! mood nil))

  (testing "a ledger with something else in it is left alone"
    (let [ledger     (helpers/new-ledger)
          connection (fluree/connect ledger)]
      (fluree/create-ledger! connection)
      (fluree/update! connection "INSERT DATA { <urn:graph> <urn:holds> 7 }")
      (with-open [m (following (settings) ledger (house))]
        (Thread/sleep 500)
        (is (= :meaning/not-ready (failure @m :meaning/not-ready)))
        (is (= [{:x 7}] (fluree/select connection "SELECT ?x { <urn:graph> <urn:holds> ?x }"))))))

  (testing "nor does one on which the service fails, or for which it gives nothing but zeros"
    (doseq [text ["crash" "nothing"]]
      (let [conn (house)]
        (change! conn (block "bad" "House" text) (for [i (range 70)] (block (str "b" i) "House" (str "boiler " i))))
        (with-open [m (following (settings) (helpers/new-ledger) conn)]
          (is (= 71 (count (found @m "heating" 71))))))))

  (testing "a block with a text that is refused is not found by what it said before"
    (let [conn (house)]
      (with-open [m (following (settings) (helpers/new-ledger) conn)]
        (is (= ["boiler-uid"] (found @m "heating")))
        (change! conn (atomic-ops/make-block-save-op "boiler-uid" "poison"))
        (is (= [] (found @m "heating" 0))))))

  (testing "a ledger that is deleted is made again when someone asks, without an edit"
    (let [ledger (helpers/new-ledger)]
      (with-open [m (following (settings) ledger (house))]
        (is (= ["boiler-uid"] (found @m "heating")))
        (fluree/drop-ledger! (fluree/connect ledger))
        (is (= :fluree/unanswered (failure @m :fluree/unanswered)))
        (is (= ["boiler-uid"] (found @m "heating"))))))

  (testing "what the log says of an error has no text of the graph"
    ;; Not `with-log`, which sees only what this thread logs.
    (let [said (atom [])]
      (with-redefs [log/*logger-factory* (log.test/logger-factory (log.test/atomic-log (fn [& entry] (swap! said conj entry) entry)) (constantly true))
                    fluree/connect       (fn [_] (throw (IllegalStateException. "Water the tomatoes")))]
        (with-open [_ (following (settings) (helpers/new-ledger) (house))]
          (let [errors (eventually #(filter (comp #{:error} second) @said) seq)]
            (is (seq errors))
            (is (not (string/includes? (pr-str errors) "tomatoes"))))))))

  (testing "a ledger that is deleted is made again"
    (let [ledger (helpers/new-ledger)
          conn   (house)]
      (with-open [m (following (settings) ledger conn)]
        (is (= ["boiler-uid"] (found @m "heating")))
        (fluree/drop-ledger! (fluree/connect ledger))
        (change! conn (block "new" "House" "boiler"))
        (is (= 2 (count (found @m "heating" 2))))))))
