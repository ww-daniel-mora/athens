(ns ^:no-doc athens.features.notifications.impl.telling
  "Telling people about something that a person did. The notification goes into their page,
  which need not be here, and without a connection it does not come. So the browser
  remembers whom it still has to tell, also when it is loaded again, and tells them when
  their page is here."
  (:require
    [athens.common-db                             :as common-db]
    [athens.common-events                         :as common-events]
    [athens.common-events.graph.composite         :as composite]
    [athens.db                                    :as db]
    [athens.features.graph.core                   :as graph]
    [athens.features.notifications.impl.inbox     :as inbox]
    [athens.features.session.core                 :as session]
    [clojure.string                               :as string]
    [re-frame.core                                :as rf]))


;; Part of what the browser saves. Each has `:owner`, who told, and of `notify` the
;; `:type`, one `:recipient`, `:trigger-uid` and `:parent-uid`. `:at-once?` says that all it
;; takes was here at that time. No text: that is in the graph.
(def ^:private untold [:athens/persist :notifications/untold])


(defn- owner
  [app-db]
  [(:user/uid (session/me app-db)) (get-in app-db [:selected-db :url])])


(defn- reads
  [{:keys [recipient trigger-uid]}]
  [[:page (inbox/page-of recipient)] [:heading trigger-uid]])


(defn- still-about-them?
  "Whether a block that mentioned someone does so still."
  [{:keys [type recipient trigger-uid]}]
  (let [text (common-db/get-block-string @db/dsdb trigger-uid)]
    (and text (or (not= :mention type) (string/includes? text recipient)))))


(def ^:private about
  "What those who are told in one edit have in common."
  #(select-keys % [:owner :type :trigger-uid :parent-uid :at-once?]))


(defn- event
  "The edit that tells those about one thing, or nil when there is nothing to tell."
  [app-db those]
  (when-some [those (seq (filter still-about-them? those))]
    (let [{:keys [trigger-uid] :as one} (first those)]
      (when-some [ops (seq (inbox/notification-ops
                             (assoc (select-keys one [:type :trigger-uid :parent-uid])
                                    :db         @db/dsdb
                                    :app-db     app-db
                                    :recipients (map :recipient those)
                                    :body       (common-db/get-block-string @db/dsdb trigger-uid))))]
        (common-events/build-atomic-event (composite/make-consequence-op {:op/type :notifications} ops))))))


;; All go through one list, one after another: what tells the first can make the inbox that
;; the next goes into.
(rf/reg-event-fx
  ::notify
  (fn [{app-db :db} [_ {:keys [type recipients trigger-uid parent-uid]}]]
    (let [all   (for [recipient (distinct recipients)
                      :when     (inbox/can-tell? app-db type recipient)
                      :let      [one {:owner (owner app-db) :type type :recipient recipient :trigger-uid trigger-uid :parent-uid parent-uid}]]
                  (assoc one :at-once? (graph/all-here? (reads one))))
          later (remove :at-once? all)]
      (when (seq all)
        {:db (update-in app-db untold #(into (vec %) (remove (set %)) all))
         :fx [[:dispatch [::tell-untold]]
              (when (seq later) [::load later])]}))))


(rf/reg-fx
  ::load
  (fn [those]
    (doseq [one those]
      (graph/when-here! (reads one) #(rf/dispatch [::tell-untold]) (constantly nil)))))


(rf/reg-event-fx
  ::connected
  (fn [{app-db :db} _]
    (let [mine (filter #(= (owner app-db) (:owner %)) (get-in app-db untold))]
      (when (seq mine)
        {:db (dissoc app-db ::telling)
         :fx [[:dispatch [::tell-untold]]
              [::load (remove (comp graph/all-here? reads) mine)]]}))))


(defn- without
  [app-db those]
  (update-in app-db untold #(into [] (remove (set those)) %)))


;; `::telling` are those whose edit is on its way. `failed` has those for whom that did not
;; work just now.
(rf/reg-event-fx
  ::tell-untold
  (fn [{app-db :db} [_ failed]]
    (let [ready (filter #(and (= (owner app-db) (:owner %))
                              (not (some #{%} failed))
                              (graph/all-here? (reads %)))
                        (get-in app-db untold))
          those (filter #(= (about (first ready)) (about %)) ready)]
      (when (and (seq those) (not (::telling app-db)))
        (if-some [edit (event app-db those)]
          {:db (assoc app-db ::telling those)
           ;; To undo one that had to wait would surprise: the person can have done other
           ;; things since.
           :fx [[:dispatch [:resolve-transact-forward edit {:undo? (:at-once? (first those))}]]
                [:dispatch [::tried those failed]]]}
          {:db (without app-db those)
           :fx [[:dispatch [::tell-untold failed]]]})))))


(rf/reg-event-fx
  ::tried
  (fn [{app-db :db} [_ those failed]]
    ;; Someone who has the notification is not told again.
    (let [told? (nil? (event app-db those))]
      {:db (cond-> (dissoc app-db ::telling)
             told? (without those))
       :fx [[:dispatch [::tell-untold (cond->> failed (not told?) (into those))]]]})))


(rf/reg-event-db
  ::forget
  (fn [app-db [_ user-uid]]
    (cond-> app-db
      (seq (get-in app-db untold)) (update-in untold #(into [] (remove (comp #{user-uid} first :owner)) %)))))
