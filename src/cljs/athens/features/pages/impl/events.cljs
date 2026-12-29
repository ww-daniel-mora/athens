(ns ^:no-doc athens.features.pages.impl.events
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.graph.atomic    :as atomic-graph-ops]
    [athens.common-events.graph.composite :as composite-ops]
    [athens.common-events.graph.ops       :as graph-ops]
    [athens.common-events.resolver.undo   :as undo-resolver]
    [athens.common.utils                  :as common.utils]
    [athens.db                            :as db]
    [athens.events.when-here              :as when-here]
    [athens.features.right-sidebar.core   :as right-sidebar]
    [athens.lib.logging.core              :as log]
    [athens.lib.mentions.core             :as mentions]
    [re-frame.core                        :as rf]))


(rf/reg-sub
  ::first-day
  (fn [db _]
    (first (:daily-notes/items db))))


(rf/reg-sub
  ::days
  (fn [db _]
    (:daily-notes/items db)))


(rf/reg-event-db
  ::reset-days
  (fn [db [_ uids]]
    (assoc db :daily-notes/items uids)))


;; The feed goes back in time, so a day that is added is older than the rest.
(rf/reg-event-db
  ::add-day
  (fn [db [_ uid]]
    (update db :daily-notes/items (comp vec distinct conj) uid)))


;; On boot the router and the daily notes view both ask for today, the second
;; one before the first's page exists. Without :daily-note/pending each would
;; add its own empty block. ::new-followup clears it.
(rf/reg-event-fx
  :daily-note/ensure-day
  (fn [{:keys [db]} [_ {:keys [uid title]}]]
    (when-not (or (db/e-by-av :block/uid uid)
                  (contains? (:daily-note/pending db) title))
      {:db       (update db :daily-note/pending (fnil conj #{}) title)
       :dispatch [:page/new {:title     title
                             :block-uid (common.utils/gen-block-uid)
                             :source    :auto-make-daily-note}]})))


(rf/reg-event-fx
  ::next-day
  (fn [_ [_ {:keys [uid] :as day}]]
    {:dispatch-n [[:daily-note/ensure-day day]
                  [::add-day uid]]}))


(rf/reg-event-fx
  ::delete-day
  (fn [{:keys [db]} [_ uid title]]
    (let [filtered-dn        (filterv #(not= % uid) (:daily-notes/items db)) ; Filter current date from daily note vec
          new-db (assoc db :daily-notes/items filtered-dn)]
      {:fx [[:dispatch [::delete title]]]
       :db new-db})))


(rf/reg-event-fx
  ::delete
  (fn [_ [_ title]]
    (log/debug "::delete:" title)
    (let [event (common-events/build-atomic-event (atomic-graph-ops/make-page-remove-op title))]
      {:fx [[:dispatch [:resolve-transact-forward event]]]})))


(rf/reg-event-fx
  :page/new
  (fn [_ [_ {:keys [title block-uid shift? source]
             :or   {shift? false}
             :as   args}]]
    (log/debug ":page/new args" (pr-str args))
    (let [followup [::new-followup title shift? source]]
      (if (common-db/get-page-uid @db/dsdb title)
        {:fx [[:dispatch followup]]}
        (let [event (common-events/build-atomic-event (graph-ops/build-page-new-op @db/dsdb title block-uid))]
          {:fx [[:dispatch-n [[:resolve-transact-forward event]
                              followup
                              ;; Nobody asked for today's note, so it is not
                              ;; opened for typing.
                              (if (= :auto-make-daily-note source)
                                [:editing/block-opened block-uid]
                                [:editing/page-made block-uid])]]]})))))


(rf/reg-event-fx
  :page/rename
  [(when-here/needs (fn [_ [_ {:keys [old-name]}]] [[:renamed (common-db/get-page-uid @db/dsdb old-name)]])
                    (fn [[_ args]] [[::not-renamed args]]))]
  (fn [_ [_ {:keys [old-name new-name callback] :as args}]]
    (log/debug "::rename args:" (pr-str (select-keys args [:old-name :new-name])))
    (let [event (common-events/build-atomic-event (graph-ops/build-page-rename-op @db/dsdb old-name new-name))]
      {:fx [[:dispatch [:resolve-transact-forward event]]
            [:invoke-callback callback]]})))


(rf/reg-event-fx
  ::not-renamed
  (fn [_ [_ {:keys [gave-up]}]]
    {:fx [(when gave-up [:invoke-callback gave-up])]}))


(rf/reg-event-fx
  ::merge
  [(when-here/needs (fn [_ [_ {:keys [from-name to-name]}]]
                      (undo-resolver/reads-to-make
                        @db/dsdb (common-events/build-atomic-event (atomic-graph-ops/make-page-merge-op from-name to-name)))))]
  (fn [_ [_ {:keys [from-name to-name callback] :as args}]]
    (log/debug "::merge args:" (pr-str (select-keys args [:from-name :to-name])))
    (let [event (common-events/build-atomic-event (atomic-graph-ops/make-page-merge-op from-name to-name))]
      {:fx [[:dispatch [:resolve-transact-forward event]]
            [:invoke-callback callback]]})))


(rf/reg-event-fx
  ::new-followup
  (fn [{:keys [db]} [_ title shift? source]]
    (log/debug "::new-followup title" title "shift?" shift?)
    (let [page-uid (common-db/get-page-uid @db/dsdb title)]
      {:db (update db :daily-note/pending disj title)
       :fx [[:dispatch-n [(cond
                            ;; The page was refused.
                            (not page-uid)
                            nil

                            shift?
                            (right-sidebar/open-item [:page title])

                            ;; A day that Athens makes for the feed stays in the feed.
                            (not= :auto-make-daily-note source)
                            [:navigate :page {:id page-uid}])]]]})))


(rf/reg-event-fx
  ::link-unlinked
  [(when-here/needs (fn [_ [_ uids]] (map #(vector :heading %) uids)))]
  (fn [_ [_ uids title]]
    (let [db    @db/dsdb
          saves (for [uid uids
                      ;; The text as it is now: it can have changed since it was found.
                      :let [string (common-db/get-block-string db uid)]
                      :when string]
                  (graph-ops/build-block-save-op db uid (mentions/link-mentions title string)))]
      (when (seq saves)
        {:fx [[:dispatch [:resolve-transact-forward
                          (common-events/build-atomic-event
                            (composite-ops/make-consequence-op {:op/type :block/unlinked-refs-link-all} saves))]]]}))))
