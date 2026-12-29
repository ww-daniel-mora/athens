(ns athens.features.pages.impl.events-test
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.graph.atomic    :as atomic-ops]
    [athens.common-events.resolver.atomic :as resolver]
    [athens.db                            :as db]
    [athens.events]
    [athens.features.graph.core           :as graph]
    [athens.features.pages.impl.events    :as events]
    [athens.features.records.core         :as records]
    [athens.features.session.core         :as session]
    [athens.lib.dates.core                :as dates]
    [athens.lib.undo.core                 :as undo]
    [athens.self-hosted.presence.events]
    [athens.util                          :as util]
    [cljs.test                            :refer-macros [deftest is testing use-fixtures]]
    [datascript.core                      :as d]
    [day8.re-frame.test                   :refer-macros [run-test-sync]]
    [re-frame.core                        :as rf]
    [re-frame.db                          :as rf-db]))


(def ^:private saved (atom nil))


(use-fixtures :each
  {:before (fn []
             (reset! saved {:dsdb @db/dsdb :app-db @rf-db/app-db :toast util/toast})
             (set! util/toast (constantly nil))
             (d/reset-conn! db/dsdb @(common-db/create-conn)))
   :after  (fn []
             (set! util/toast (:toast @saved))
             (graph/forget!)
             (d/reset-conn! db/dsdb (:dsdb @saved))
             (reset! rf-db/app-db (:app-db @saved)))})


(defn- signed-in
  [check]
  (run-test-sync
    ;; Outside the browser: sending edits to the server and changing the address.
    (rf/reg-fx :athens.features.sync.impl.effects/send! identity)
    (rf/reg-fx :navigate! identity)
    (reset! rf-db/app-db
            (-> {:remote/rollback-tx-data {}}
                (session/account-changed {:user/uid "ada" :user/display-name "Ada"})
                (undo/reset)))
    (check)))


(def ^:private two-pages
  (reduce (fn [db op] (:db (resolver/apply-event db (common-events/build-atomic-event op))))
          common-db/empty-db
          [(atomic-ops/make-page-new-op "Red")
           (atomic-ops/make-page-new-op "Blue")
           (atomic-ops/make-block-new-op "red000001" {:page/title "Red" :relation :first})]))


(defn- uid-of
  [title]
  (common-db/get-page-uid @db/dsdb title))


(deftest merging-a-page
  (signed-in
    (fn []
      (let [heard (atom [])
            merge [::events/merge {:from-name "Red" :to-name "Blue" :callback #(swap! heard conj :merged)}]]
        (testing "waits, and gives up, when what it needs cannot be loaded"
          (let [told (records/pages two-pages)]
            (d/reset-conn! db/dsdb (records/graph told))
            (graph/forget!)
            (graph/told! @db/dsdb {:put told} {:put told})
            (graph/on-missing! (constantly false))
            (rf/dispatch merge)
            (is (= [] @heard))
            (is (some? (uid-of "Red")))))
        (testing "merges it, and calls back, when all is here"
          (graph/forget!)
          (d/reset-conn! db/dsdb two-pages)
          (rf/dispatch merge)
          (is (= [:merged] @heard))
          (is (nil? (uid-of "Red"))))))))


(deftest deleting-a-day-of-the-feed
  (signed-in
    (fn []
      (testing "takes it out of the feed by its uid, and deletes the page by its title"
        (rf/dispatch [:page/new {:title "January 05, 2026" :block-uid "day000005"}])
        (rf/dispatch [::events/reset-days ["01-06-2026" "01-05-2026" "01-04-2026"]])
        (rf/dispatch [::events/delete-day "01-05-2026" "January 05, 2026"])
        (is (= ["01-06-2026" "01-04-2026"] (:daily-notes/items @rf-db/app-db)))
        (is (nil? (uid-of "January 05, 2026")))))))


(deftest a-day-that-was-made
  (signed-in
    (fn []
      (let [day (dates/get-day (dates/uid-to-date "01-05-2026") 0)]
        (testing "is made again after it was deleted"
          (rf/dispatch [:daily-note/ensure-day day])
          (rf/dispatch [::events/delete (:title day)])
          (is (nil? (uid-of (:title day))))
          (rf/dispatch [:daily-note/ensure-day day])
          (is (some? (uid-of (:title day)))))))))


(deftest the-feed
  (let [before @rf-db/app-db]
    (try
      (testing "goes back in time, also from one year to the one before, each day once"
        (rf/dispatch-sync [::events/reset-days ["01-02-2027"]])
        (doseq [day ["01-01-2027" "12-31-2026" "12-31-2026" "12-30-2026"]]
          (rf/dispatch-sync [::events/add-day day]))
        (is (= ["01-02-2027" "01-01-2027" "12-31-2026" "12-30-2026"]
               (:daily-notes/items @rf-db/app-db))))
      (finally
        (reset! rf-db/app-db before)))))
