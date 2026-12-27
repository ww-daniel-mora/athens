(ns athens.self-hosted.web.api-v1.collection
  "Every list of the API. All have the same form:

      {\"data\": [...], \"meta\": {\"nextCursor\": \"...\"}}

  and are asked for with `limit` and `cursor`. `nextCursor` is null at the end of the
  list, and otherwise the `cursor` that asks for what follows. It says after which
  item to go on, not how many came before, so nothing is missed or repeated when
  others come or go meanwhile."
  (:require
    [athens.self-hosted.web.api-v1.problem :as problem]
    [clojure.edn                           :as edn]
    [malli.core                            :as m])
  (:import
    (java.util
      Base64)))


(def query
  "What a request for any list can ask."
  [:map
   [:limit {:optional true :description "How many items to answer with, at most."} [:int {:min 1 :max 1000 :default 50}]]
   [:cursor {:optional true :description "The `nextCursor` of the answer before this one."} [:string {:max 60000}]]])


(defn of
  "The schema of a list of `item`."
  [item]
  [:map
   [:data [:vector item]]
   [:meta [:map
           [:nextCursor {:description "Asks for what follows. Null at the end of the list."} [:maybe :string]]]]])


(defn- write-cursor
  [list-name position-schema position]
  (when-not (m/validate position-schema position)
    (throw (ex-info "An item of this list has no place in it" {:list list-name})))
  (.encodeToString (.withoutPadding (Base64/getUrlEncoder))
                   (.getBytes (pr-str [list-name position]) "UTF-8")))


(defn- read-cursor
  "The position in the cursor, or nil when it is not one of this list. It comes from
  outside, so it can hold anything."
  [list-name position-schema cursor]
  (try
    (let [[its-list position] (edn/read-string (String. (.decode (Base64/getUrlDecoder) ^String cursor) "UTF-8"))]
      (when (and (= list-name its-list) (m/validate position-schema position))
        position))
    (catch RuntimeException _ nil)
    ;; Deep nesting.
    (catch StackOverflowError _ nil)))


(defn answer
  "The response with the part of a list that a request asks for.

  - `:list-name`: data that tells this list from all others. A cursor of another list
    is refused.
  - `:position`: gives the place of an item in the list. Clients can read it, so
    nothing secret.
  - `:position-schema`: what such a place looks like. A cursor can be forged, and one
    with anything else in it is refused.
  - `:fetch`: gives up to `n` items that come after a position, or from the start when
    that is nil. Nil when what the list is about is not there."
  [{:keys [limit cursor]} {:keys [list-name position position-schema fetch]}]
  (let [after (some->> cursor (read-cursor list-name position-schema))
        limit (or limit 50)]
    (if (and cursor (nil? after))
      (problem/validation-failed "This cursor is not one of this list. Ask without a cursor to start over.")
      (if-some [items (some-> (fetch after (inc limit)) vec)]
        (let [more? (< limit (count items))
              items (if more? (pop items) items)]
          {:status 200
           :body   {:data items
                    :meta {:next-cursor (when more? (write-cursor list-name position-schema (position (peek items))))}}})
        (problem/not-found "What this list is about has just been removed.")))))


(defn sorted
  "`:fetch` for a list that is in memory, in order of `position`, or in the order that
  `compare-positions` gives."
  ([position items]
   (sorted position items compare))
  ([position items compare-positions]
   (let [items (sort-by position compare-positions items)]
     (fn [after n]
       (into []
             (comp (drop-while #(and after (not (pos? (compare-positions (position %) after)))))
                   (take n))
             items)))))


(defn newest-first
  "The order of `sorted` that has the largest position first."
  [a b]
  (compare b a))
