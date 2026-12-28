(ns athens.events.remote
  "`re-frame` events related to `:remote/*`."
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events.graph.ops       :as graph-ops]
    [athens.db                            :as db]
    [athens.features.graph.core           :as graph]
    [athens.features.kept-edits.core      :as kept-edits]
    [athens.features.notifications.core   :as notifications]
    [athens.features.own-edits.core       :as own-edits]
    [athens.features.records.core         :as records]
    [athens.lib.embeds.core               :as embeds]
    [athens.lib.logging.core              :as log]
    [athens.lib.undo.core                 :as undo]
    [athens.util                          :as util]
    [clojure.string                       :as string]
    [datascript.core                      :as d]
    [re-frame.core                        :as rf]
    [re-frame.db                          :as rf-db]))


;; Connection Management

(rf/reg-event-fx
  :remote/connect!
  (fn [_ [_ remote-db]]
    (log/info ":remote/connect!" (pr-str (:url remote-db)))
    {:remote/client-connect! remote-db
     :fx                     [[:dispatch [:conn-status :connecting]]]}))


;; Edits that the server has not answered for
;;
;; They are on this device too, for when the page is loaded again before the answer.

(defn- owner
  "Whose edits these are: those of an account on a server."
  ([db]
   (when-some [uid (get-in db [:auth/current-user :user/uid])]
     (owner db uid)))
  ([db user-uid]
   (str user-uid " " (get-in db [:selected-db :url]))))


(defn keep-own-edits!
  "From now on, what is on this device follows what is in the app's db."
  []
  (add-watch rf-db/app-db ::keep-own-edits
             (fn [_ _ {before :remote/own-edits} {now :remote/own-edits :as db}]
               (when-not (identical? before now)
                 (if (and now (owner db))
                   (kept-edits/keep-only! (owner db) (own-edits/events now))
                   ;; This page forgets them, for example when it is left.
                   (kept-edits/let-go!))))))


(rf/reg-event-fx
  :remote/connect-with-kept-edits!
  (fn [{:keys [db]} [_ remote-db]]
    {:remote/read-kept-edits! {:owner (owner db) :then [:remote/kept-edits-read remote-db]}}))


(rf/reg-fx
  :remote/read-kept-edits!
  (fn [{:keys [owner then]}]
    (.then (kept-edits/read owner)
           (fn [events]
             (when (nil? events)
               (util/toast #js {:id          "kept-edits"
                                :status      "warning"
                                :title       "Your last changes may be missing"
                                :description "This device did not say which changes it still has. Reload this page to try again."
                                :duration    js/Infinity}))
             (rf/dispatch (conj then events))))))


(rf/reg-event-fx
  :remote/kept-edits-read
  (fn [{:keys [db]} [_ remote-db events]]
    (when (seq events)
      (log/info "Edits from before this page was loaded:" (count events)))
    ;; The server refuses an edit with another name than the account has now.
    {:db (assoc db :remote/own-edits (own-edits/unmade (map #(dissoc % :event/presence-id) events)))
     :fx [(when (seq events) [:dispatch [:db/not-synced]])
          [:dispatch [:remote/connect! remote-db]]]}))


;; For who logs out: their edits go off this device.
(rf/reg-event-fx
  :remote/forget-kept-edits
  (fn [{:keys [db]} [_ user-uid]]
    (when user-uid
      {:remote/forget-kept-edits! (owner db user-uid)
       :dispatch                  (notifications/forget-remembered user-uid)})))


(rf/reg-event-fx
  :remote/ask-to-lose-edits
  (fn [{:keys [db]} [_ then]]
    {:remote/ask-to-lose-edits! {:owner (owner db)
                                 :ids   (map (comp str :event/id) (own-edits/events (:remote/own-edits db)))
                                 :then  then}}))


;; Dispatches `then` when there are no edits without an answer, or when they may go. `ids`
;; are those of this tab. Another one can have left some on the device.
(rf/reg-fx
  :remote/ask-to-lose-edits!
  (fn [{:keys [owner ids then]}]
    (.then (kept-edits/kept-ids owner)
           (fn [kept]
             (let [unsaved (count (into kept ids))]
               (when (or (zero? unsaved)
                         (js/window.confirm (str "The server does not have your last changes yet (" unsaved "). "
                                                 "Press Cancel to keep them, or OK to log out and lose them.")))
                 (rf/dispatch then)))))))


(rf/reg-fx
  :remote/forget-kept-edits!
  (fn [owner]
    (kept-edits/forget-all! owner)))


;; Losing a connection for a moment is normal on a phone and nothing to report.
(def ^:private offline-notice-delay-ms 5000)


;; An outage lasts until we are connected and the server has answered for every
;; edit. When it cannot save, it lets us connect and closes the connection again.
(rf/reg-event-fx
  :remote/connection-lost
  (fn [{:keys [db]} _]
    (let [outage (or (:remote/outage db) (random-uuid))]
      (cond-> {:db         (-> (assoc db :remote/outage outage)
                               (dissoc :remote/reading :remote/waiting))
               :remote/no-answers nil
               :dispatch-n [[:presence/clear]
                            [:conn-status :reconnecting]]}
        (not (:remote/outage db))
        (assoc :dispatch-later [{:ms offline-notice-delay-ms :dispatch [:remote/still-offline outage]}])))))


(rf/reg-event-fx
  :remote/still-offline
  (fn [{:keys [db]} [_ outage]]
    (when (= outage (:remote/outage db))
      {:remote/offline-notice true})))


(rf/reg-event-fx
  :remote/all-answered
  (fn [{:keys [db]} _]
    (cond-> {:fx [[:dispatch [:db/sync]]]}
      (:remote/outage db)
      (assoc :db (dissoc db :remote/outage)
             :remote/offline-notice false
             :remote/outage-over nil))))


(rf/reg-fx
  :remote/offline-notice
  (fn [show?]
    (if show?
      (util/toast #js {:id          "offline"
                       :status      "warning"
                       :title       "Changes are not on the server yet"
                       :description (if (kept-edits/can-keep?)
                                      "You can keep editing. Your changes are kept on this device, and are sent when there is a connection. If you close this page first, they are sent the next time you open Athens here."
                                      "You can keep editing. Keep this page open: your changes are sent as soon as that works again.")
                       :duration    js/Infinity})
      (util/dismiss-toast "offline"))))


;; The server has a newer version than this page and refused it.
(rf/reg-event-fx
  :remote/other-version
  (fn [{:keys [db]} _]
    ;; No longer an outage, which would end by itself.
    {:db                        (dissoc db :remote/outage)
     :remote/offline-notice     false
     :remote/new-version-notice nil
     :dispatch                  [:conn-status :disconnected]}))


(rf/reg-fx
  :remote/new-version-notice
  (fn [_]
    (util/toast #js {:id          "new-version"
                     :status      "warning"
                     :title       "Athens has a new version"
                     :description (if (kept-edits/can-keep?)
                                    "Reload this page to go on. What you wrote is kept on this device."
                                    "Reload this page to go on. Copy what you wrote just now first: it may not be saved.")
                     :duration    js/Infinity
                     :action      #js {:label   "Reload"
                                       :onClick #(.reload js/location)}})))


;; The server has sent what we missed, and now waits for what it missed.
(rf/reg-event-fx
  :remote/connected
  (fn [{:keys [db]} _]
    (let [unanswered (own-edits/events (:remote/own-edits db))]
      (log/info ":remote/connected")
      {:fx [[:remote/accept-edits! unanswered]
            [:remote/ask-for-parts! {:missed? (some? (:remote/stale db))}]
            [:dispatch-n (for [uids (partition-all 1000 (:remote/stale db))]
                           [:remote/read-part {:uids (vec uids)}])]
            [:dispatch [:conn-status :connected]]
            [:dispatch notifications/notify-remembered]
            (when (empty? unanswered)
              [:dispatch [:remote/all-answered]])]})))


(rf/reg-event-fx
  :remote/connection-failed
  (fn [_ _]
    (log/warn ":remote/connection-failed")
    {:fx [[:dispatch-n [[:alert/js "Couldn't connect to remote workspace."]
                        [:conn-status :disconnected]]]]}))


(rf/reg-event-fx
  :remote/disconnect!
  (fn [{:keys [db]} _]
    {:db                        (dissoc db :remote/outage)
     :remote/client-disconnect! nil
     :remote/offline-notice     false
     :dispatch-n                [[:remote/forget-graph]
                                 [:presence/clear]]}))


(defn make-edit!
  "Makes an edit in the graph here, to be sent to the server. Returns the app's db. Throws
  when it cannot be made."
  [db event]
  (update db :remote/own-edits (fnil own-edits/make! own-edits/none) db/dsdb event))


(defn- with-own-edits
  "The app's db with these edits. Undo compares the graph before an edit with the one
  after it, and what comes from the server goes before the edits that have no answer."
  [db edits]
  (reduce (fn [db [_ event :as edit]] (undo/update-edit db (:event/id event) edit))
          (assoc db :remote/own-edits edits)
          (own-edits/with-graph-before edits)))


;; Remote graph related events

(defn- replace-graph!
  "Makes the graph that of the server."
  [records]
  (let [graph (records/graph records)]
    ;; Paused, because the views would process it all as one change.
    (graph/pause!)
    (common-db/reset-conn! db/dsdb graph)
    (graph/forget!)
    (graph/told! graph {:put records} {:put records})
    (graph/follow!)))


(defn- keep-graphs-before
  "The app's db, whose position is that of the graph that came just now, with the graphs
  from before the edits that this graph may have already. `old` is the position until now.

  Such a graph is right for undo only if nobody else's change went in between. The edit
  is then the entry of the log that `:remote/graphs-before` has it under."
  [{:remote/keys [position own-edits] :as db} old]
  (if (= (:log-id old) (:log-id position))
    (reduce (fn [db [n [_ event :as edit]]]
              (let [seq (+ (:seq old) 1 n)]
                (cond-> db
                  (<= seq (:seq position)) (assoc-in [:remote/graphs-before (:event/id event) seq] edit))))
            db
            (map-indexed vector (own-edits/with-graph-before own-edits)))
    (dissoc db :remote/graphs-before)))


(defn- receive
  "The app's db after something that the server said, of which `narrow` tells what is about
  the part of the graph that is here."
  [db change narrow]
  (let [taken (volatile! nil)
        edits (own-edits/receive! (:remote/own-edits db own-edits/none) db/dsdb change
                                  (fn [graph change] (vreset! taken (narrow graph change))))]
    (graph/told! (own-edits/server-graph edits @db/dsdb) change @taken)
    (with-own-edits db edits)))


(defn- editing-block
  "Uid and saved text of the block being edited, or nil if it is not in the graph."
  [app-db db]
  (let [uid   (embeds/own-uid (:editing/uid app-db))
        block (when uid (d/entity db [:block/uid uid]))]
    (when-some [string (:block/string block)]
      {:uid uid :string string})))


(defn- note-gone-while-editing
  "Remembers the block the user is typing in when someone else deletes it, or moves it to
  where nothing is here.
  The draft is in the editor, not here, and only reaches us when the editor
  tries to save it, see :remote/block-gone. The user's own deletions do not
  come this way: they are already applied when the server confirms them."
  [app-db was-editing db {:keys [remove]}]
  (let [{:keys [uid]} was-editing]
    (if (and uid (not (common-db/known? db uid)))
      (assoc app-db :remote/gone-while-editing (assoc was-editing :deleted? (boolean (some #{uid} remove))))
      app-db)))


;; Parts of the graph
;;
;; The server sends all pages at the start, and blocks when they are asked for.

(rf/reg-event-fx
  :remote/read-part
  (fn [_ [_ question after]]
    {:remote/read-part! {:question question :after after}}))


(rf/reg-event-db
  :remote/reading
  (fn [db [_ id question]]
    (assoc-in db [:remote/reading id] question)))


(defn- for-part
  "What of a change goes into the graph here."
  [graph change]
  (records/for-part graph change graph/whole-page?))


;; A long answer comes in many parts, and all that is on the screen is drawn again for each
;; that goes into the graph. So most of them wait until there is as much as went in before.
;; `:remote/waiting` has by question the records that wait, and how many went in.

(defn- let-in
  "The app's db after the records that wait went into the graph. They are of the graph
  before the next change, so this comes before each of those."
  [db]
  (reduce-kv (fn [db question {:keys [records]}]
               (cond-> (assoc-in db [:remote/waiting question :records] [])
                 (seq records) (-> (receive {:put records :remove []} (fn [_ change] change))
                                   (update-in [:remote/waiting question :went-in] + (count records)))))
             db
             (:remote/waiting db)))


(defn- part-of-many
  "The app's db after a part of an answer, which goes into the graph now or later."
  [db question records next]
  (let [db (update-in db [:remote/waiting question]
                      (fn [{waiting :records :keys [went-in]}]
                        {:records (into (or waiting []) records) :went-in (or went-in 0)}))
        {waiting :records :keys [went-in]} (get-in db [:remote/waiting question])]
    (cond-> db
      (or (nil? next) (<= went-in (count waiting))) let-in
      (nil? next)                                   (update :remote/waiting dissoc question))))


(rf/reg-event-fx
  :remote/part-received
  (fn [{:keys [db]} [_ {:keys [id records next]}]]
    ;; One that was asked for on another connection is asked for again.
    (when-some [question (get-in db [:remote/reading id])]
      (let [uids   (:uids question)
            change {:put    records
                    :remove (into [] (remove (into #{} (map :block/uid) records)) uids)}
            was    (editing-block db @db/dsdb)
            ;; Of what is near, the first part is enough.
            next   (when-not (:distance question) next)
            db'    (-> (if uids
                         (receive (let-in db) change for-part)
                         (part-of-many db question records next))
                       (note-gone-while-editing was @db/dsdb change)
                       (update :remote/reading dissoc id)
                       (update :remote/stale #(not-empty (reduce disj % uids))))]
        (cond
          next
          {:db db' :fx [[:dispatch [:remote/read-part question next]]]}
          uids       {:db db'}
          :else      {:db db' :remote/part-answered question})))))


(rf/reg-fx
  :remote/part-answered
  (fn [question]
    (graph/answered! question)))


(rf/reg-fx
  :remote/no-answers
  (fn [_]
    (graph/connection-lost!)))


(defn- catch-up
  "The app's db after missing too much. `records` has all pages as they are now. The
  blocks that are here can be old, and are asked for again: `:remote/stale`."
  [db records]
  (let [pages  (into #{} (map :page/uid) records)
        ;; Without the own edits: a page that one of those took away is in this.
        graph  (own-edits/server-graph (:remote/own-edits db) @db/dsdb)
        here   (map :v (d/datoms graph :aevt :block/uid))
        {blocks false gone true} (group-by #(some? (:node/title (d/entity graph [:block/uid %]))) (remove pages here))]
    (-> (receive db {:put records :remove (vec gone)} (fn [_ change] change))
        (assoc :remote/stale (set blocks)))))


;; All pages, when connecting for the first time or after missing too much.
;; Edits the server has not answered for go on top of it.
(rf/reg-event-fx
  :remote/graph-received
  (fn [{:keys [db]} [_ {:keys [records log-id seq]}]]
    (let [old (:remote/position db)
          was (editing-block db @db/dsdb)
          db  (-> (assoc db :remote/position {:log-id log-id :seq seq})
                  (keep-graphs-before old))]
      {:db (if (= log-id (:log-id old))
             (catch-up db records)
             (do (replace-graph! records)
                 (-> (with-own-edits (dissoc db :remote/stale)
                       (own-edits/make-again! (:remote/own-edits db own-edits/none) db/dsdb))
                     ;; Only pages came. The block can be in the new graph too.
                     (note-gone-while-editing was @db/dsdb {:remove []}))))
       :fx [[:dispatch [:stage/success-db-load]]]})))


(rf/reg-event-db
  :remote/forget-graph
  (fn [db _]
    (dissoc db :remote/own-edits :remote/position :remote/graphs-before :remote/stale :remote/reading :remote/waiting)))


(defn- all-answered-fx
  "For when an answer came: says so when there is no edit left to wait for."
  [db]
  (when (empty? (:remote/own-edits db))
    [:dispatch [:remote/all-answered]]))


(def ^:private block-deleted-title
  "This block was deleted while you were typing")


(rf/reg-fx
  ::save-where-it-is-now
  (fn [{:keys [uid string]}]
    (let [offer! #(rf/dispatch [::offer-unsaved-text string])]
      (graph/when-here! [[:heading uid]]
                        ;; Someone can have deleted it since.
                        #(if (common-db/known? @db/dsdb uid)
                           (rf/dispatch [:block/save {:uid uid :string string}])
                           (offer!))
                        offer!))))


;; An editor tried to save text to a block that is not in the graph.
(rf/reg-event-fx
  :remote/block-gone
  (fn [{:keys [db]} [_ {:keys [uid string]}]]
    (let [gone     (:remote/gone-while-editing db)
          changed? (not (or (string/blank? string) (= string (:string gone))))]
      (when (= uid (:uid gone))
        {:db (dissoc db :remote/gone-while-editing)
         :fx [(when changed?
                (if (:deleted? gone)
                  [:remote/offer-unsaved-text! {:title block-deleted-title :text string}]
                  [::save-where-it-is-now {:uid uid :string string}]))]}))))


(rf/reg-event-fx
  ::offer-unsaved-text
  (fn [_ [_ string]]
    {:remote/offer-unsaved-text! {:title "Your edit wasn't saved" :text string}}))


(defn- refused-text
  "Text the user typed in event that is not in the graph now that the event is gone."
  [db event]
  (->> (graph-ops/extract-atomics (:event/op event))
       (filter #(= :block/save (:op/type %)))
       (map :op/args)
       (remove (fn [{:block/keys [uid string]}]
                 (or (string/blank? string)
                     (= string (:block/string (d/entity db [:block/uid uid]))))))
       (map :block/string)
       (string/join "\n")))


;; For text that has no place in the graph any more. Stays until dismissed: it
;; is the only copy.
(rf/reg-fx
  :remote/offer-unsaved-text!
  (fn [{:keys [title text]}]
    (util/toast (clj->js {:status      "error"
                          :title       title
                          :description text
                          :duration    js/Infinity
                          :action      {:label   "Copy text"
                                        :onClick #(util/copy-to-clipboard! text)}}))))


(defn- edit-refused
  [db event]
  (let [id        (:event/id event)
        edits     (:remote/own-edits db)
        ;; A rejection carries only the id; what was typed is in our own copy.
        own-event (own-edits/find edits id)
        db'       (-> db
                      ;; Those have this edit in them.
                      (dissoc :remote/graphs-before)
                      (with-own-edits (own-edits/forget! edits db/dsdb id))
                      (undo/forget-edit id))
        text      (when own-event (refused-text @db/dsdb own-event))]
    {:db db'
     :fx [(all-answered-fx db')
          (when-not (string/blank? text)
            [:remote/offer-unsaved-text!
             {:title (if (= :block-missing (get-in event [:reject/data :reason]))
                       block-deleted-title
                       "Your edit wasn't saved")
              :text  text}])]}))


(rf/reg-fx
  :remote/part-refused
  (fn [question]
    (graph/refused! question)))


;; The answer to an edit or to a question.
(rf/reg-event-fx
  :remote/edit-refused
  (fn [{db :db} [_ event]]
    (log/debug ":remote/edit-refused event:" (pr-str event))
    (if-some [question (get-in db [:remote/reading (:event/id event)])]
      {:db                  (-> (let-in db)
                                (update :remote/waiting dissoc question)
                                (update :remote/reading dissoc (:event/id event)))
       :remote/part-refused question}
      (edit-refused db event))))


;; Everyone receives an edit before its sender is told that it was accepted. Only
;; an edit that was already part of the graph we received is still waiting here. The
;; graph from before it is known only when nobody else's change came between: undo does
;; nothing otherwise, as it could take back what someone else wrote.
(rf/reg-event-fx
  :remote/event-accepted
  (fn [{:keys [db]} [_ {:event/keys [id seq]}]]
    (when (and (own-edits/find (:remote/own-edits db) id)
               (<= seq (get-in db [:remote/position :seq])))
      (let [before (get-in db [:remote/graphs-before id seq])
            db'    (cond-> (-> db
                               (update :remote/graphs-before dissoc id)
                               (with-own-edits (own-edits/forget! (:remote/own-edits db) db/dsdb id)))
                     before (undo/update-edit id before))]
        {:db db'
         :fx [(all-answered-fx db')]}))))


(defn- current-page
  "Uid and title of the page on screen, or that the block on screen is on. Nil when
  there is none."
  [app-db db]
  (let [{:keys [template path-params]} (:current-route app-db)
        {:keys [title id]}             path-params
        block                          (cond
                                         (string/starts-with? (str template) "/page-t/") (d/entity db [:node/title title])
                                         id                                              (d/entity db [:block/uid id]))
        page                           (last (take-while some? (iterate common-db/child-of-or-property-of block)))]
    (when page
      {:uid (:block/uid page) :title (:node/title page)})))


(defn- apply-change
  [db {:keys [seq remove] :as change}]
  (let [on-screen   (current-page db @db/dsdb)
        own?        (own-edits/find (:remote/own-edits db) (:id change))
        was-editing (editing-block db @db/dsdb)
        db'         (let-in db)
        ;; For undo. An older edit that has no answer yet is not in it: the server went by.
        before      (own-edits/server-graph (:remote/own-edits db') @db/dsdb)
        db'         (cond-> (-> db'
                                (receive change for-part)
                                (note-gone-while-editing was-editing @db/dsdb change)
                                (assoc-in [:remote/position :seq] seq))
                      own? (undo/update-edit (:id change) [before own?]))]
    {:db db'
     :fx [(all-answered-fx db')
          (when (and (not own?) (some #{(:uid on-screen)} remove))
            [:dispatch-n [[:alert/js (str "Someone deleted the page \"" (:title on-screen) "\", or merged it into another one.")]
                          [:navigate :home]]])]}))


(rf/reg-event-fx
  :remote/apply-change
  (fn [{:keys [db]} [_ {:keys [seq id] :as change}]]
    (log/debug ":remote/apply-change" seq (pr-str id))
    (let [next-seq (inc (get-in db [:remote/position :seq]))]
      (cond
        (= seq next-seq) (apply-change db change)
        ;; We missed one. Connecting again gets everything after our position.
        (> seq next-seq) {:remote/reconnect! nil}))))
