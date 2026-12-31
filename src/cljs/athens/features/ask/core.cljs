(ns athens.features.ask.core
  "Ask: questions about the notes, which a language model answers from the blocks that fit.

  There is one question at a time. It stays, with its answer, until the next one, also
  while the search box is closed. A question is a map:

  - `:text`: the question.
  - `:stage`: `:working` until the server says something, then `:answered`, or `:failed`.
  - `:answer`: its `:text`, and the `:blocks` that the numbers in it are for, `[1]` for the
    first. Each block has its `:uid`, its `:string` and its `:page`, a title. The text is nil
    when nothing in the notes fits. `:model` is the name of the model that wrote it.
  - `:further`: nil, `:working` while the model looks further for a fuller answer, `:done`,
    or `:failed`. The answer stays until the fuller one is there.
  - `:problem`: after a failure, what the server said about it, or nil.

  Changes nothing in the graph."
  (:require
    [athens.features.graphs.core  :as graphs]
    [athens.features.session.core :as session]
    [athens.lib.dates.core        :as dates]
    [clojure.string               :as str]
    [re-frame.core                :as rf]))


(defn question?
  "Checks whether a text reads as a question and not as the name of a page: it ends in a
  question mark, or has three words or more and starts with one that asks, in English."
  [text]
  (boolean (or (re-find #"[?？؟]\s*$" text)
               (re-find #"(?i)^\s*(who|whose|what|when|where|why|how|which)(['’]s)?\s+\S+\s+\S" text))))


(defn enabled?
  "Checks whether someone can ask here: the server has a language model for it, and the
  person who is signed in opened this graph to agents. Takes the app state. Without it, a
  view that calls this updates when the answer changes."
  ([] @(rf/subscribe [::enabled?]))
  ([db]
   (and (session/can? db :ask)
        (graphs/open-to-agents? db))))


(rf/reg-sub ::enabled? (fn [db _] (enabled? db)))


(defn question
  "Returns the question, or nil before the first one. Takes the app state. Without it, a
  view that calls this updates when the question or its answer changes."
  ([] @(rf/subscribe [::question]))
  ([db] (::question db)))


(rf/reg-sub ::question (fn [db _] (question db)))


(defn- send!
  "The effect that asks the server. `id` says which question an answer is for."
  [id body]
  {:method     :post
   :path       "/answers"
   :body       (assoc body :today (:title (dates/get-day)))
   :on-success [::answered id]
   :on-failure [::failed id]})


(rf/reg-event-fx
  ::ask
  (fn [{:keys [db]} [_ id text]]
    (let [text (str/trim text)]
      (when (and (enabled? db) (not= "" text))
        {:db  (assoc db ::question {:id id :text text :stage :working})
         :api (send! id {:question text})}))))


(defn ask!
  "Asks a question in place of the one before, whose answer is not waited for any longer.
  Does nothing for a blank text, or where nobody can ask."
  [text]
  (rf/dispatch [::ask (random-uuid) text]))


(defn- change
  "Changes the question with this id. Leaves another one alone."
  [db id f & arguments]
  (if (= id (:id (::question db)))
    (assoc db ::question (apply f (::question db) arguments))
    db))


(rf/reg-event-db
  ::answered
  (fn [db [_ id {:keys [text blocks model]}]]
    (change db id (fn [{:keys [further] :as question}]
                    (cond-> (assoc question
                                   :stage  :answered
                                   :answer {:text   text
                                            :model  model
                                            :blocks (mapv #(-> % (select-keys [:uid :string]) (assoc :page (:title (:page %)))) blocks)})
                      further (assoc :further :done))))))


(rf/reg-event-db
  ::failed
  (fn [db [_ id {:keys [body]}]]
    (change db id (fn [{:keys [further] :as question}]
                    (assoc question (if further :further :stage) :failed :problem (:detail body))))))


(rf/reg-event-fx
  ::look-further
  (fn [{:keys [db]} [_ id]]
    (let [{:keys [text stage answer further]} (::question db)]
      (when (and (= :answered stage) (:text answer) (not= :working further))
        {:db  (update db ::question #(-> % (dissoc :problem) (assoc :id id :further :working)))
         :api (send! id {:question text :before {:text (:text answer) :blocks (mapv :uid (:blocks answer))}})}))))


(defn look-further!
  "Lets the model look for more and answer again. Does nothing without an answer, or while
  it does that already."
  []
  (rf/dispatch [::look-further (random-uuid)]))


(rf/reg-event-db
  ::stop
  (fn [db [_ id]]
    (let [{:keys [stage further]} (::question db)]
      (cond
        (= :working stage)   (dissoc db ::question)
        (= :working further) (update db ::question #(-> % (dissoc :further) (assoc :id id)))
        :else                db))))


(defn stop!
  "Stops waiting for the server. A first answer stays, and a question without one goes away.
  Does nothing when nothing is on its way."
  []
  (rf/dispatch [::stop (random-uuid)]))
