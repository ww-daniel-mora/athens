(ns athens.features.notifications.impl.telling-test
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.graph.atomic    :as atomic-ops]
    [athens.common-events.resolver.atomic :as resolver]
    [athens.db                            :as db]
    [athens.events]
    [athens.features.graph.core           :as graph]
    [athens.features.notifications.core   :as notifications]
    [athens.features.records.core         :as records]
    [athens.util                          :as util]
    [athens.views.comments.core]
    [cljs.test                            :refer-macros [async deftest is use-fixtures]]
    [datascript.core                      :as d]
    [re-frame.core                        :as rf]
    [re-frame.db                          :as rf-db]))


(def ^:private saved (atom nil))


;; Bob has an inbox with something in it.
(def ^:private server
  (reduce (fn [db op] (:db (resolver/apply-event db (common-events/build-atomic-event op))))
          common-db/empty-db
          [(atomic-ops/make-page-new-op "Page")
           (atomic-ops/make-page-new-op "athens/inbox")
           (atomic-ops/make-page-new-op "@bob")
           (atomic-ops/make-page-new-op "@carol")
           (atomic-ops/make-block-new-op "b1" {:page/title "Page" :relation :first})
           (atomic-ops/make-block-new-op "b2" {:page/title "Page" :relation :last})
           (atomic-ops/make-block-new-op "inbox" {:page/title "@bob" :relation {:page/title "athens/inbox"}})
           (atomic-ops/make-block-new-op "old" {:block/uid "inbox" :relation :first})]))


(defn- comes!
  [question uids]
  (let [change {:put (mapv #(records/of server %) uids)}]
    (d/transact! db/dsdb (records/tx @db/dsdb change))
    (graph/told! @db/dsdb change change)
    (when question
      (graph/answered! question))))


(use-fixtures :each
  {:before (fn []
             (reset! saved {:dsdb @db/dsdb :app-db @rf-db/app-db :restore (rf/make-restore-fn) :toast util/toast :store util/local-storage-set!})
             (set! util/local-storage-set! (constantly nil))
             (rf/reg-fx :athens.features.sync.impl.effects/send! (constantly nil))
             (reset! rf-db/app-db {:auth/instance-features {:notifications true :comments true}
                                   :selected-db            {:url "here"}
                                   :auth/current-user      {:user/uid "u1" :user/display-name "alice"}
                                   :users/directory        [{:user/display-name "alice"} {:user/display-name "bob"}]})
             (d/reset-conn! db/dsdb (records/graph (records/pages server)))
             (graph/forget!)
             (graph/told! @db/dsdb {:put (records/pages server)} {:put (records/pages server)})
             (comes! nil ["b1" "b2"]))
   :after  (fn []
             (set! util/toast (:toast @saved))
             (set! util/local-storage-set! (:store @saved))
             ((:restore @saved))
             (graph/forget!)
             (graph/on-missing! (constantly false))
             (d/reset-conn! db/dsdb (:dsdb @saved))
             (reset! rf-db/app-db (:app-db @saved)))})


(defn- in-inbox
  "What the new notifications of bob say, and about which block."
  []
  (for [uid (common-db/get-children-uids @db/dsdb [:block/uid "inbox"])
        :when (not= "old" uid)
        :let [of #(:block/string (get (common-db/get-block-property-document @db/dsdb [:block/uid uid]) %))]]
    [(of "athens/notification/type") (of "athens/notification/body")]))


(defn- connect!
  []
  (graph/on-missing! (constantly true))
  (graph/connected! false)
  (rf/dispatch-sync notifications/notify-remembered)
  (comes! {:near (common-db/get-page-uid server "@bob")} ["inbox" "old"]))


(defn- remembered
  []
  (count (get-in @rf-db/app-db [:athens/persist :notifications/untold])))


(defn- in-turn
  "Calls each of these when the events of the one before it are handled."
  [& fs]
  (when-some [[f & more] (seq fs)]
    (f)
    (js/setTimeout #(apply in-turn more) 250)))


(deftest someone-who-is-mentioned-without-a-connection
  (async done
         (let [toasts (atom 0)]
           (set! util/toast #(swap! toasts inc))
           (in-turn
             #(rf/dispatch-sync [:block/save {:uid "b1" :string "ask [[@bob]]"}])
             ;; A pause in the typing, and another.
             #(rf/dispatch-sync [:check-for-mentions "b1" "ask [[@bob]]"])
             (fn []
               (is (= [1 0] [(remembered) @toasts]))
               (connect!))
             (fn []
               (is (= [["[[athens/notification/type/mention]]" "ask [[@bob]]"]] (in-inbox)) "is told once with a connection")
               (is (zero? (remembered))))
             done))))


(deftest someone-who-is-mentioned-no-longer
  (async done
         (in-turn
           #(rf/dispatch-sync [:block/save {:uid "b1" :string "ask [[@bob]]"}])
           #(rf/dispatch-sync [:block/save {:uid "b1" :string "ask nobody"}])
           connect!
           #(is (= [[] 0] [(in-inbox) (remembered)]))
           done)))


(deftest a-comment-without-a-connection
  (async done
         (in-turn
           #(rf/dispatch-sync [:comment/write-comment "b1" "thread" "see this [[@bob]]" "alice"])
           (fn []
             (is (= ["see this [[@bob]]"]
                    (d/q '[:find [?s ...] :where [?b :block/string ?s] [(= ?s "see this [[@bob]]")]] @db/dsdb))
                 "is made at once")
             (is (= 1 (remembered)))
             (connect!))
           #(is (= [["[[athens/notification/type/comment]]" "see this [[@bob]]"]] (in-inbox)))
           done)))


(deftest someone-without-an-inbox-who-is-mentioned-twice
  (async done
         (let [inbox #(common-db/get-children-uids @db/dsdb [:block/uid (get-in (common-db/get-page-document @db/dsdb [:node/title "@carol"])
                                                                                [:block/properties "athens/inbox" :block/uid])])]
           (in-turn
             (fn []
               (swap! rf-db/app-db update :users/directory conj {:user/display-name "carol"})
               (rf/dispatch-sync [:block/save {:uid "b1" :string "ask [[@carol]]"}])
               (rf/dispatch-sync [:block/save {:uid "b2" :string "tell [[@carol]]"}]))
             (fn []
               (is (= 2 (count (inbox))) "is told both, also when both can be told at once")
               (is (zero? (remembered))))
             done))))


(deftest who-logs-out
  (async done
         (in-turn
           #(rf/dispatch-sync [:block/save {:uid "b1" :string "ask [[@bob]]"}])
           #(is (= 1 (remembered)))
           #(rf/dispatch-sync (notifications/forget-remembered "u1"))
           #(is (zero? (remembered)) "leaves nothing behind")
           done)))
