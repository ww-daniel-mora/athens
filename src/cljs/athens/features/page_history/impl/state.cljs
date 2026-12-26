(ns ^:no-doc athens.features.page-history.impl.state
  "What is known of the history that is shown, and which versions to ask for."
  (:require
    [athens.features.page-history.impl.film :as film]))


(def ^:private page-size 200)
(def ^:private ahead 4)
(def ^:private kept 40)
(def ^:private at-once 3)
(def ^:private letters-a-second 26)
(def ^:private longest-seconds 4)
(def ^:private pause-ms 350)


(defn start
  [title uid]
  ;; :id tells answers for an earlier history from those for this one.
  {:id (random-uuid) :title title :uid uid :status :loading :versions [] :pages {} :asked #{} :at 0 :speed 1})


(defn last-change
  [{:keys [versions]}]
  (count versions))


;; What to ask the server for

(defn versions-query
  [{:keys [versions]}]
  (cond-> {:limit page-size}
    (seq versions) (assoc :before (:version/seq (first versions)))))


(defn- seq-of
  "Which entry of the log to ask for to get the page after change `n`. Before the
  first change is the entry before it, 0 when there is none."
  [{:keys [versions]} n]
  (if (zero? n)
    (dec (:version/seq (first versions)))
    (:version/seq (nth versions (dec n)))))


(defn- with-page
  [state n page]
  (-> state
      (assoc-in [:pages n] page)
      (update :asked disj n)
      (update :pages #(into {} (filter (fn [[k _]] (or (= k (:shown state)) (<= (abs (- k (:at state))) kept)))) %))))


(def ^:private no-page {:lines []})


(defn- wanted
  "The versions to show now and soon that are not there yet, the most urgent first."
  [{:keys [at playing? pages asked] :as state}]
  (->> (concat [at (dec at)] (when playing? (range (inc at) (+ at ahead 1))))
       (filter #(<= 0 % (last-change state)))
       (remove #(or (pages %) (asked %)))))


;; Going from change to change

(defn- show
  "Shows the version it is at, when that is there. Until then the one before stays."
  [{:keys [pages at playing? change] :as state}]
  (cond
    (and playing? change) state
    (pages at) (assoc state :shown at)
    :else state))


(defn- begin
  "Starts typing the next change, when both versions are there."
  [{:keys [playing? change at pages] :as state}]
  (if (and playing? (nil? change) (pages at) (pages (inc at)))
    (assoc state :typed 0 :change (film/change (:lines (pages at)) (:lines (pages (inc at)))))
    state))


(defn ask
  "The state with what it asks for now, and `[n seq]` for each of those."
  [state]
  (if (not= :ready (:status state))
    [state []]
    (let [state (if (and (not (contains? (:pages state) 0)) (zero? (seq-of state 0)))
                  (with-page state 0 no-page)
                  state)
          asks  (vec (take (- at-once (count (:asked state))) (wanted state)))]
      [(-> state (update :asked into asks) show begin)
       (mapv (juxt identity #(seq-of state %)) asks)])))


(defn receive-versions
  "Adds older versions, newest first as the server sends them."
  [state versions]
  (let [state (update state :versions #(into (vec (rseq (vec versions))) %))]
    (cond
      (= page-size (count versions)) state
      (empty? (:versions state))     (assoc state :status :empty)
      :else                          (assoc state :status :ready :at (last-change state)))))


(defn receive-page
  "`document` is nil when the page was not there."
  [state n document]
  (with-page state n (if document
                       {:title (:page/title document) :lines (film/lines document) :document document}
                       no-page)))


(defn- stop
  [state]
  (dissoc state :playing? :change :typed))


(defn go-to
  [state n]
  (assoc (stop state) :at (max 0 (min n (last-change state)))))


(defn play
  [state]
  (cond-> (assoc state :playing? true)
    (= (:at state) (last-change state)) (assoc :at 0)))


(defn pause
  [{:keys [change at] :as state}]
  (cond-> (stop state)
    change (assoc :at (inc at))))


(defn tick
  "The state `ms` later."
  [{:keys [playing? change typed at speed] :as state} ms]
  (if-not (and playing? change)
    state
    (let [length (:length change)
          ;; For each millisecond, at speed 1.
          rate   (/ (max letters-a-second (/ length longest-seconds)) 1000)
          typed  (+ typed (* ms speed rate))]
      (if (< typed (+ length (* pause-ms rate)))
        (assoc state :typed typed)
        (cond-> (-> state (dissoc :change :typed) (assoc :at (inc at)))
          (= (inc at) (last-change state)) stop)))))


;; What there is to see

(defn position
  [{:keys [at change typed]}]
  (if (and change (pos? (:length change)))
    (+ at (min 1 (/ typed (:length change))))
    at))


(defn scene
  "What `page` needs, and nothing that changes while a change is typed."
  [{:keys [pages shown change at]}]
  (cond
    change {:number (inc at) :title (:title (pages (inc at))) :change change}
    shown  (let [{:keys [title lines]} (pages shown)
                 before (pages (dec shown))]
             {:number shown :title title :lines lines :change (when before (film/change (:lines before) lines))})))


(defn page
  [{:keys [number title lines change]} typed]
  (merge {:number number :title title :lines lines}
         (when change (film/moment change (or typed (:length change))))))
