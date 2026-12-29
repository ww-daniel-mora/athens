(ns athens.features.find.core
  "Finds blocks in the whole graph. The server does it, as the client may hold only a
  part of the graph.

  A block found is

      {:block/uid    \"b1\"
       :block/string \"its text\"
       :block/page   {:block/uid \"p1\" :node/title \"Its page\"}
       :block/path   [the blocks that it is under, from the top of the page]
       :block/open   \"b1\"}

  `:block/open` is the uid to open for it. For a comment that is the block that it is
  about."
  (:require
    [athens.features.session.core :as session]
    [athens.lib.wire.core         :as wire]
    [re-frame.core                :as rf]))


(def ^:private typing-pause-ms 150)


;; The newest question of each that asks.
(defonce ^:private questions (atom {}))


(defn- commented
  "The block that a comment is about, from the path of the comment. Nil when the path
  is not that of a comment."
  [path]
  (some (fn [[above {:keys [property]}]]
          (when (= ":comment/threads" property) above))
        (partition 2 1 path)))


(defn- read-block
  [json]
  (let [{:keys [uid string page path]} (wire/internal json)]
    {:block/uid    uid
     :block/string string
     :block/page   {:block/uid (:uid page) :node/title (:title page)}
     :block/path   (mapv (fn [{:keys [uid string]}] {:block/uid uid :block/string string}) path)
     :block/open   (or (:uid (commented path)) uid)}))


(rf/reg-event-fx
  ::ask
  (fn [_ [_ asker question filters {:keys [limit on-found silent?]}]]
    ;; Someone who types asks for the last thing typed only.
    (when (= question (get @questions asker))
      {:api {:path       "/blocks"
             :query      (cond-> filters limit (assoc :limit limit))
             :all?       (nil? limit)
             :read       (if limit #(mapv read-block (:data %)) read-block)
             :on-success [::found asker question on-found]
             :on-failure [::failed asker question silent?]}})))


(rf/reg-event-fx
  ::found
  (fn [_ [_ asker question on-found blocks]]
    (when (= question (get @questions asker))
      (on-found blocks))
    {}))


(rf/reg-event-fx
  ::failed
  (fn [_ [_ asker question silent? _error]]
    (when (and (not silent?) (= question (get @questions asker)))
      {:toast (clj->js {:status "error" :title "Couldn't search the blocks" :description "Athens does not answer."})})))


(defn forget!
  "Drops the question of `asker`, and its answer."
  [asker]
  (swap! questions dissoc asker))


(defn blocks!
  "Calls `on-found` with the blocks that fit all `filters`, the newest first. The
  filters are those of `GET /api/v1/blocks`, like `{:text \"dragon\"}`.

  `asker` is a value that names who asks. A new question of the same asker replaces the
  one before, so an answer never comes after that of a later question. With `:limit` it
  asks for that many and waits until nobody types, and else for all, at once."
  [asker filters {:keys [limit] :as options}]
  (let [question (random-uuid)]
    (swap! questions assoc asker question)
    (if limit
      (js/setTimeout #(rf/dispatch [::ask asker question filters options]) typing-pause-ms)
      (rf/dispatch [::ask asker question filters options]))))


(rf/reg-event-fx
  ::ask-by-meaning
  (fn [{:keys [db]} [_ & question]]
    (when (session/can? db :search-by-meaning)
      {:dispatch (into [::ask] question)})))


(defn blocks-like!
  "Calls `on-found` with up to `limit` blocks that mean something close to `text`, also
  in other words, the closest first. It asks once nobody types.

  It never calls it when the server cannot search by meaning, and shows no message
  then, as this only adds to a search for words. `asker` is as for `blocks!`."
  [asker text {:keys [limit on-found]}]
  (let [question (random-uuid)]
    (swap! questions assoc asker question)
    (js/setTimeout #(rf/dispatch [::ask-by-meaning asker question {:like text} {:limit limit :on-found on-found :silent? true}])
                   typing-pause-ms)))
