(ns athens.lib.saving.core
  "Whether what someone changed is saved. Where each change counts at once and there is no
  button for it, the screen has to say so: a change goes out with `save`, and `outcome` is
  what became of it."
  (:require
    [re-frame.core :as rf]))


(defn save
  "Returns the effects that send `request`, a map for the `:api` effect with an
  `:on-success` and an `:on-failure`, and leave the rest of `db` alone. Each of these two
  gets its answer as without this."
  [db {:keys [on-success on-failure] :as request}]
  (let [{:keys [waiting] :or {waiting 0} :as now} (::now db)]
    {:db  (assoc db ::now {:waiting (inc waiting)
                           ;; What fails while something else is on its way is not forgotten.
                           :failed? (and (pos? waiting) (:failed? now))})
     :api (assoc request
                 :on-success [::settled false on-success]
                 :on-failure [::settled true on-failure])}))


(rf/reg-event-fx
  ::settled
  (fn [{:keys [db]} [_ failed? event answer]]
    {:db       (update db ::now #(-> %
                                     (update :waiting (fnil dec 1))
                                     (update :failed? (fn [before?] (or before? failed?)))))
     :dispatch (conj event answer)}))


(defn forget
  "Returns `db` without the outcome of earlier changes, for when someone goes on to
  something else. What is still on its way is not forgotten."
  [db]
  (cond-> db
    (not (pos? (get-in db [::now :waiting] 0))) (dissoc ::now)))


(rf/reg-sub
  ::outcome
  (fn [db _]
    (when-some [{:keys [waiting failed?]} (::now db)]
      (cond
        (pos? waiting) :saving
        failed?        :failed
        :else          :saved))))


(defn outcome
  "Returns `:saving` while a change is on its way, then `:failed` when the server refused one
  of those that were on their way together, and otherwise `:saved`. Nil when nothing was
  changed since `forget`. A view that calls this updates when the answer changes."
  []
  @(rf/subscribe [::outcome]))
