(ns athens.features.meaning.core
  "Finds blocks by what they mean, also when they share no word with the question.

  A service of the installation turns each block into a vector, and Athens keeps these in a
  Fluree ledger of its own. The work goes on in the background: an edit never waits for
  it, and what is found can be a little behind the graph."
  (:require
    [athens.features.meaning.impl.service  :as service]
    [athens.features.meaning.impl.texts    :as texts]
    [athens.features.meaning.impl.vectors  :as vectors]
    [athens.lib.ai-service.core            :as ai-service]
    [athens.lib.logging.core                 :as log]
    [athens.self-hosted.components.metrics :as metrics]
    [clojure.string                        :as string])
  (:import
    (clojure.lang
      ExceptionInfo)
    (java.nio.charset
      StandardCharsets)
    (java.security
      MessageDigest)
    (java.util
      HexFormat)
    (java.util.concurrent
      ArrayBlockingQueue
      TimeUnit)))


(def ^:private batch-size
  "How many texts go to the service at once. Some take no more."
  32)


(def ^:private batches-at-once
  "How many batches are sent before looking at the graph again, so that new edits do not
  wait for all of a large graph."
  30)


(def ^:private longest-pause-ms (* 5 60 1000))


(defn- mark
  "Tells one text from all others."
  [^String text]
  (let [digest (.digest (MessageDigest/getInstance "SHA-256") (.getBytes text StandardCharsets/UTF_8))]
    (subs (.formatHex (HexFormat/of) digest) 0 24)))


(defn- because-of-text?
  "Whether an error can come from one of the texts that were sent."
  [ex]
  (let [{:keys [type status]} (ex-data ex)]
    (or (#{:ai-service/refused :meaning/no-direction} type)
        ;; Some services fail like this on a text that they cannot read.
        (= 500 status))))


(defn- embed
  "The items with their `:vector`, without one where the service cannot take the text of
  that item. Throws when it takes no text at all."
  [{:keys [text-prefix] :as asked} items]
  (try
    (mapv #(assoc %1 :vector %2) items (service/vectors asked text-prefix (map :text items)))
    (catch ExceptionInfo ex
      (when-not (because-of-text? ex)
        (throw ex))
      (service/vectors asked text-prefix ["test"])
      (if (next items)
        (into [] (mapcat #(embed asked [%])) items)
        items))))


(defn- step!
  "Brings the ledger closer to the graph. `done` is a map from uid to mark: what the ledger
  has, and the texts that the service cannot take. Returns the new `done` and how many blocks are
  `:left`."
  [{:keys [conn asked connection]} done]
  (let [marked (update-vals (texts/all @conn) (juxt mark identity))
        gone   (remove #(contains? marked %) (keys done))
        stale  (for [[uid [mark text]] marked
                     :when (not= mark (done uid))]
                 {:uid uid :mark mark :text text})
        now    (partition-all batch-size (take (* batch-size batches-at-once) stale))]
    (metrics/gauge-set! :athens/meaning-blocks-waiting (count stale))
    (doseq [uids (partition-all 1000 gone)]
      (vectors/replace! connection uids nil))
    (doseq [[i items] (map-indexed vector now)]
      (vectors/replace! connection (map :uid items) (filter :vector (embed asked items)))
      (metrics/gauge-set! :athens/meaning-blocks-waiting (max 0 (- (count stale) (* batch-size (inc i))))))
    {:done (into (apply dissoc done gone) (comp cat (map (juxt :uid :mark))) now)
     :left (max 0 (- (count stale) (* batch-size batches-at-once)))}))


(defn- wait-for-change
  "Returns when there was a change and then none for `pause-ms`, as someone who types
  changes a block many times. But after 30 pauses at the latest."
  [^ArrayBlockingQueue changed pause-ms]
  (.take changed)
  (loop [left 30]
    (when (and (pos? left) (.poll changed pause-ms TimeUnit/MILLISECONDS))
      (recur (dec left)))))


(defn- work!
  "Follows the graph until the thread is interrupted."
  [{:keys [^ArrayBlockingQueue changed pause-ms opened open] :as meaning}]
  (loop [done nil, failures 0]
    (let [{:keys [done left]}
          (try
            (let [known      @opened
                  connection (or known (reset! opened (open)))]
              (step! (assoc meaning :connection connection)
                     (or (when known done) (vectors/marks connection))))
            (catch InterruptedException ex
              (throw ex))
            (catch Exception ex
              (let [{:keys [type]} (ex-data ex)]
                ;; Not the message of just any exception: it can quote a text.
                (log/error "Cannot bring the search by meaning up to date. It is tried again."
                           (.getName (class ex)) (pr-str (select-keys (ex-data ex) [:type :status]))
                           (if (= "meaning" (some-> type namespace)) (ex-message ex) ""))
                (when (= :fluree/unanswered type)
                  ;; The ledger may be deleted at any time.
                  (reset! opened nil)))
              nil))]
      (cond
        ;; What was saved is not known, so the ledger is asked again.
        (nil? left)   (do (Thread/sleep (long (min longest-pause-ms (* pause-ms (bit-shift-left 1 (min 20 failures))))))
                          (recur nil (inc failures)))
        (pos? left)   (recur done 0)
        :else         (do (wait-for-change changed pause-ms)
                          (recur done 0))))))


(defn follow!
  "Starts to follow the graph in `conn`, and returns what `like` and `stop!` need, or nil when
  the settings have no `:url`. `fluree` is the configuration of the ledger for the vectors,
  which nothing else may use: it is made when it is not there, and made again when the
  model, the dimensions or the prefix of texts are others than before.

  The settings:

  - `:url`, `:model`, `:key`, `:timeout-ms`: see `athens.lib.ai-service.core/service`.
  - `:dimensions`: how long a vector is. As long as the model makes them when nil.
  - `:text-prefix`, `:query-prefix`: what the model wants before the text of a block, and
    before a question.
  - `:min-score`: from 0 to 1. Blocks that are less close to a question are not found.
  - `:pause-ms`: how long to wait after a change, 2 seconds when left out."
  [{:keys [model dimensions text-prefix query-prefix min-score pause-ms] :as settings} fluree conn]
  (when-some [ai (ai-service/service settings)]
    (let [changed (ArrayBlockingQueue. 1)
          meaning {:conn         conn
                   :changed      changed
                   :pause-ms     (or pause-ms 2000)
                   :min-score    (or min-score 0)
                   :query-prefix query-prefix
                   :questions    (atom {})
                   :names        (atom {})
                   :asked        {:service ai :dimensions dimensions :text-prefix text-prefix}
                   :opened       (atom nil)
                   :open         #(vectors/open! fluree (pr-str [1 model dimensions (str text-prefix)]))}
          thread  (Thread. #(try (work! meaning) (catch InterruptedException _ nil)) "meaning")]
      (add-watch conn ::changed (fn [_ _ _ _] (.offer changed true)))
      (.setDaemon thread true)
      (.start thread)
      (assoc meaning :thread thread))))


(defn stop!
  "Stops following the graph. What was sent to the ledger just before can still be saved."
  [{:keys [conn ^Thread thread]}]
  (remove-watch conn ::changed)
  (.interrupt thread)
  (.join thread 10000))


(defn- question
  "The vector of a question. Those of the last ones are kept: whoever reads a list in parts
  asks the same again each time, and a service can cost money."
  [{:keys [asked questions query-prefix]} text]
  (or (@questions text)
      (let [[numbers] (service/vectors asked query-prefix [text])]
        (swap! questions #(assoc (if (< (count %) 100) % {}) text numbers))
        numbers)))


(defn- vectors-of-names
  "The vectors of the names as arrays, in their order, with nil for one that the service
  cannot take. They are kept until another call has other names."
  [{:keys [asked names]} wanted]
  (locking names
    (doseq [batch (partition-all batch-size (remove #(contains? @names %) (distinct wanted)))]
      ;; Batch by batch, so that a call that fails has not worked in vain.
      (swap! names into (map (juxt :text #(some-> (:vector %) float-array))) (embed asked (map #(hash-map :text %) batch))))
    (mapv (swap! names select-keys wanted) wanted)))


(defn- closeness
  ^double [^floats a ^floats b]
  (let [n (min (alength a) (alength b))]
    (loop [i 0, sum 0.0]
      (if (< i n)
        (recur (inc i) (+ sum (* (aget a i) (aget b i))))
        sum))))


(defn alike
  "Tells how close in meaning each of `texts` is to each of `names`, which are short, like
  titles. Returns a vector for each text, with a score from -1 to 1 for each name, both in
  the order given. A name that the service cannot take has -1.

  The first call sends all names to the service, which can take long. Later ones send only
  names that the call before did not have. Throws what `ai-service/ask!` throws, and
  `:meaning/other-dimensions` when the service does not give what the settings ask for."
  [{:keys [asked query-prefix] :as meaning} names texts]
  (if (and (seq names) (seq texts))
    (let [of-names (vectors-of-names meaning names)]
      (into []
            (comp (partition-all batch-size)
                  (mapcat #(service/vectors asked query-prefix %))
                  (map float-array)
                  (map (fn [of-text] (mapv #(if % (closeness of-text %) -1.0) of-names))))
            texts))
    (mapv (constantly []) texts)))


(defn like
  "Returns up to `n` blocks that mean something close to `text`, as [uid score], the closest
  first. A block that has just changed can be found by what it said before, and one that is gone can still
  be there.

  Throws `:meaning/not-ready` while the ledger is not open, `:fluree/unanswered` when it is
  away, `:meaning/other-dimensions` when the service does not give what the settings ask for,
  and what `ai-service/ask!` throws."
  [{:keys [opened changed min-score] :as meaning} text n]
  (let [connection (or @opened (throw (ex-info "The search by meaning is not ready" {:type :meaning/not-ready})))
        numbers    (question meaning (string/trim text))]
    (try
      (vectors/nearest connection numbers min-score n)
      (catch ExceptionInfo ex
        ;; It may have been deleted. Then it is made again now, not at the next edit.
        (reset! opened nil)
        (.offer ^ArrayBlockingQueue changed true)
        (throw ex)))))
