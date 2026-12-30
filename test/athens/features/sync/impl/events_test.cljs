(ns athens.features.sync.impl.events-test
  "What the events of the connection do with what they are given. Each test hands them
  an answer of the server, as the socket does."
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.graph.atomic    :as atomic-ops]
    [athens.common-events.resolver.atomic :as atomic-resolver]
    [athens.common-events.resolver.undo   :as undo-resolver]
    [athens.db                            :as db]
    [athens.events]
    [athens.features.graph.core           :as graph]
    [athens.features.kept-edits.core      :as kept-edits]
    [athens.features.own-edits.core       :as own-edits]
    [athens.features.records.core         :as records]
    [athens.features.session.core         :as session]
    [athens.features.sync.core            :as sync]
    [athens.features.sync.impl.client     :as client]
    [athens.lib.undo.core                 :as undo]
    [athens.util                          :as util]
    [cljs.test                            :refer-macros [async deftest is testing use-fixtures]]
    [datascript.core                      :as d]
    [day8.re-frame.test                   :refer-macros [run-test-sync]]
    [re-frame.core                        :as rf]
    [re-frame.db                          :as rf-db]))


(def ^:private saved (atom nil))


(def ^:private toasts (atom []))


(use-fixtures :each
  {:before (fn []
             (reset! saved {:dsdb @db/dsdb :app-db @rf-db/app-db})
             (let [conn (common-db/create-conn)]
               (doseq [op [(atomic-ops/make-page-new-op "Page")
                           (atomic-ops/make-block-new-op "b1" {:page/title "Page" :relation :first})
                           (atomic-ops/make-block-save-op "b1" "original")]]
                 (atomic-resolver/resolve-transact! conn (common-events/build-atomic-event op)))
               (d/reset-conn! db/dsdb @conn))
             (reset! rf-db/app-db
                     (undo/reset {:current-route   {:template "/home"}
                                  :remote/position {:log-id "log" :seq 0}})))
   :after  (fn []
             (graph/forget!)
             (d/reset-conn! db/dsdb (:dsdb @saved))
             (reset! rf-db/app-db (:app-db @saved)))})


(defn- edit!
  "Applies op optimistically, as typing does, and returns its event."
  [op]
  (let [event  (common-events/build-atomic-event op)
        before @db/dsdb]
    (swap! rf-db/app-db #(-> (:db (sync/make-edit % event))
                             (undo/push-undo (:event/id event) [before event])))
    event))


(defn- reject!
  [event]
  (reset! toasts [])
  (with-redefs [util/toast #(swap! toasts conj (.-description %))]
    (rf/dispatch-sync [:athens.features.sync.impl.events/edit-refused
                       (common-events/build-event-rejected (:event/id event) "Not allowed" {})])))


(defn- change-of
  "What the server, which has the graph without our edits, says when it accepts an event."
  [event]
  (let [next   (inc (get-in @rf-db/app-db [:remote/position :seq]))
        ours   (own-edits/with-graph-before (:remote/own-edits @rf-db/app-db))
        before (if (seq ours) (ffirst ours) @db/dsdb)
        {:keys [db tx-data]} (atomic-resolver/apply-event before event)]
    [:athens.features.sync.impl.events/apply-change (assoc (records/changed before db tx-data) :id (:event/id event) :seq next)]))


(defn- from-server!
  [event]
  (rf/dispatch-sync (change-of event)))


(defn- late-save!
  "What :block/save reports when an editor saves to a block that is gone."
  [uid text]
  (reset! toasts [])
  (with-redefs [util/toast #(swap! toasts conj (.-description %))]
    (rf/dispatch-sync (sync/late-save uid text))))


(defn- block-string
  [uid]
  (:block/string (d/entity @db/dsdb [:block/uid uid])))


(defn- pending-count
  []
  (count (own-edits/events (:remote/own-edits @rf-db/app-db))))


(deftest the-graph-that-arrives-is-that-of-the-server
  (let [server (reduce (fn [db op] (:db (atomic-resolver/apply-event db (common-events/build-atomic-event op))))
                       common-db/empty-db
                       [(atomic-ops/make-page-new-op "Other")
                        (atomic-ops/make-block-new-op "a" {:page/title "Other" :relation :first})
                        (atomic-ops/make-block-save-op "a" "to [[Other]]")])
        sent   (-> (common-events/build-graph-loaded-event (records/all server) "another log" 5)
                   common-events/serialize common-events/deserialize :event/args)]
    (rf/dispatch-sync [:athens.features.sync.impl.events/graph-received sent])
    (is (= (records/all server) (records/all @db/dsdb)))
    (is (= {:log-id "another log" :seq 5} (:remote/position @rf-db/app-db)))))


(defn- answer!
  "What the server says to a question: a part of its graph `db`."
  [question db uids & [next]]
  (let [id (random-uuid)]
    (rf/dispatch-sync [:athens.features.sync.impl.events/reading id question])
    (rf/dispatch-sync [:athens.features.sync.impl.events/part-received {:id id :seq 1 :records (into [] (keep #(records/of db %)) uids) :next next}])))


(deftest a-client-that-has-a-part-of-the-graph
  (let [server  @db/dsdb
        page    (common-db/get-page-uid server "Page")
        whole   {:near page}
        missing #(graph/loading? :page "Page")]
    (rf/dispatch-sync [:athens.features.sync.impl.events/graph-received {:records (records/pages server) :log-id "another log" :seq 1}])
    (testing "has no blocks at the start, and knows that some are missing"
      (is (nil? (block-string "b1")))
      (is (missing)))
    (testing "leaves out what others change there"
      (rf/dispatch-sync [:athens.features.sync.impl.events/apply-change (assoc (records/changed server
                                                                                                (:db (atomic-resolver/apply-event server (common-events/build-atomic-event (atomic-ops/make-block-save-op "b1" "theirs"))))
                                                                                                [])
                                                                               :put [(records/of server "b1")] :id (random-uuid) :seq 2)])
      (is (nil? (block-string "b1")))
      (is (= 2 (get-in @rf-db/app-db [:remote/position :seq]))))
    (testing "has the blocks that it asked for, and nothing is missing"
      (answer! whole server ["b1"])
      (is (= "original" (block-string "b1")))
      (is (not (missing)))
      (is (empty? (:remote/reading @rf-db/app-db))))
    (testing "does nothing with an answer to a connection that is gone"
      (rf/dispatch-sync [:athens.features.sync.impl.events/part-received {:id (random-uuid) :seq 1 :records [(assoc (records/of server "b1") :block/string "old")]}])
      (is (= "original" (block-string "b1"))))))


(deftest an-own-edit-stays-on-the-part-that-comes
  (let [server @db/dsdb]
    (edit! (atomic-ops/make-block-save-op "b1" "mine"))
    (answer! {:near "b1"} server ["b1"])
    (is (= "mine" (block-string "b1")))
    (is (= 1 (pending-count)))))


(deftest what-is-here-is-brought-up-to-date-after-missing-too-much
  (let [apply!  (fn [db & ops] (reduce (fn [db op] (:db (atomic-resolver/apply-event db (common-events/build-atomic-event op)))) db ops))
        start   (apply! @db/dsdb
                        (atomic-ops/make-block-new-op "b2" {:page/title "Page" :relation :last})
                        (atomic-ops/make-block-save-op "b2" "goes away")
                        (atomic-ops/make-page-new-op "Gone")
                        (atomic-ops/make-block-new-op "b3" {:page/title "Gone" :relation :last}))
        server  (apply! start
                        (atomic-ops/make-block-save-op "b1" "newer")
                        (atomic-ops/make-block-remove-op "b2")
                        (atomic-ops/make-page-remove-op "Gone")
                        (atomic-ops/make-page-new-op "New"))]
    (d/reset-conn! db/dsdb start)
    (rf/dispatch-sync [:athens.features.sync.impl.events/graph-received {:records (records/pages server) :log-id "log" :seq 9}])
    (testing "the pages at once, and nothing that is on screen goes away meanwhile"
      (is (= ["New" "Page"] (sort (keep :page/title (records/pages @db/dsdb)))))
      (is (= "original" (block-string "b1"))))
    (testing "the blocks when the server has answered for them"
      (is (= #{"b1" "b2" "b3"} (:remote/stale @rf-db/app-db)))
      (answer! {:uids ["b1" "b2" "b3"]} server ["b1"])
      (is (= "newer" (block-string "b1")))
      (is (= [nil nil] (map block-string ["b2" "b3"])))
      (is (nil? (:remote/stale @rf-db/app-db))))))


(deftest a-page-that-goes-away-is-told
  (let [opened (atom [])
        page!  (fn [title]
                 (swap! rf-db/app-db assoc :current-route {:template "/page-t/:title" :path-params {:title title}})
                 (reset! opened [])
                 (run-test-sync
                   (rf/reg-event-fx ::told (fn [_ [_ title]] (swap! opened conj title) nil))
                   (rf/dispatch (change-of (common-events/build-atomic-event (atomic-ops/make-page-remove-op "Page")))))
                 @opened)
        start  @db/dsdb
        app-db @rf-db/app-db]
    (sync/on-change! :page-gone (fn [{:keys [title]}] [[::told title]]))
    (testing "when someone else deletes it"
      (is (= ["Page"] (page! "Page"))))
    (d/reset-conn! db/dsdb start)
    (reset! rf-db/app-db app-db)
    (testing "not when another one is on screen"
      (is (= [] (page! "Elsewhere"))))))


(deftest rejected-edit-is-removed
  (testing "the server's rejection carries only the event id"
    (let [event (edit! (atomic-ops/make-block-save-op "b1" "rejected"))]
      (is (= "rejected" (block-string "b1")))
      (reject! event)
      (is (= "original" (block-string "b1")))
      (is (zero? (pending-count)))
      (is (zero? (undo/count-undo @rf-db/app-db))))))


(deftest edits-that-do-not-depend-on-the-rejected-one-survive
  (let [rejected (edit! (atomic-ops/make-block-save-op "b1" "rejected"))]
    (edit! (atomic-ops/make-block-new-op "b2" {:page/title "Page" :relation :last}))
    (edit! (atomic-ops/make-block-save-op "b2" "kept"))
    (reject! rejected)
    (is (= "original" (block-string "b1")))
    (is (= "kept" (block-string "b2")))
    (is (= 2 (pending-count)))))


(deftest edits-that-depend-on-the-rejected-one-have-no-effect
  (let [created (edit! (atomic-ops/make-block-new-op "b2" {:page/title "Page" :relation :last}))
        nested  (edit! (atomic-ops/make-block-new-op "b3" {:block/uid "b2" :relation :first}))]
    (reject! created)
    (is (nil? (d/entity @db/dsdb [:block/uid "b2"])))
    (is (nil? (d/entity @db/dsdb [:block/uid "b3"])))
    (is (= 1 (pending-count)) "the dependent edit waits for the server's own answer")
    (reject! nested)
    (is (zero? (pending-count)))
    (is (= "original" (block-string "b1")))))


(deftest refused-text-is-offered-back
  (testing "text that is not in the graph can still be copied"
    (reject! (edit! (atomic-ops/make-block-save-op "b1" "what I typed")))
    (is (= ["what I typed"] @toasts)))
  (testing "a refused edit without lost text says nothing"
    (reject! (edit! (atomic-ops/make-block-open-op "b1" false)))
    (is (= [] @toasts))
    (reject! (edit! (atomic-ops/make-block-save-op "b1" "original")))
    (is (= [] @toasts))))


(deftest text-typed-in-a-block-someone-else-deletes-is-offered-back
  (let [delete-b1 #(common-events/build-atomic-event (atomic-ops/make-block-remove-op "b1"))]
    (testing "typed since the last save"
      (swap! rf-db/app-db assoc :editing/uid "b1")
      (from-server! (delete-b1))
      (late-save! "b1" "original and more")
      (is (= ["original and more"] @toasts))
      (late-save! "b1" "original and more")
      (is (= [] @toasts) "offered once"))
    (testing "not when what the editor has is blank"
      (d/reset-conn! db/dsdb (:db (atomic-resolver/apply-event @db/dsdb (common-events/build-atomic-event (atomic-ops/make-block-new-op "b7" {:page/title "Page" :relation :last})))))
      (swap! rf-db/app-db assoc :editing/uid "b7")
      (from-server! (common-events/build-atomic-event (atomic-ops/make-block-remove-op "b7")))
      (late-save! "b7" "  ")
      (is (= [] @toasts)))
    (testing "not for a block that was not being edited"
      (late-save! "b8" "from nowhere")
      (is (= [] @toasts)))))


(deftest deleting-a-block-without-unsaved-text-says-nothing
  (testing "nothing was typed since the last save"
    (swap! rf-db/app-db assoc :editing/uid "b1")
    (from-server! (common-events/build-atomic-event (atomic-ops/make-block-remove-op "b1")))
    (late-save! "b1" "original")
    (is (= [] @toasts))))


(deftest deleting-my-own-block-says-nothing
  (swap! rf-db/app-db assoc :editing/uid "b1")
  (let [event (edit! (atomic-ops/make-block-remove-op "b1"))]
    (from-server! event)
    (late-save! "b1" "half a thought")
    (is (= [] @toasts))))


(deftest an-outage-lasts-until-every-edit-is-answered
  (let [notices (atom [])
        back    (atom 0)
        lose!   #(rf/dispatch [:athens.features.sync.impl.events/connection-lost])
        outage  #(:remote/outage @rf-db/app-db)]
    (run-test-sync
      (rf/reg-fx :athens.features.sync.impl.events/offline-notice #(swap! notices conj %))
      (rf/reg-fx :athens.features.sync.impl.events/reconnected-notice #(swap! back inc))
      (rf/reg-fx :athens.features.sync.impl.effects/accept-edits! identity)
      (rf/reg-fx :athens.features.sync.impl.effects/ask-for-parts! identity)
      (rf/reg-fx :athens.features.sync.impl.effects/outage-over! identity)
      (rf/reg-fx :dispatch-later identity)
      (let [event (edit! (atomic-ops/make-block-save-op "b1" "typed"))]
        (lose!)
        (let [first-outage (outage)]
          (testing "connecting again does not end it while an edit is not saved"
            (rf/dispatch [:athens.features.sync.impl.events/connected])
            (lose!)
            (is (= first-outage (outage)))
            (rf/dispatch [:athens.features.sync.impl.events/still-offline first-outage])
            (is (= [true] @notices)))
          (testing "the answer does"
            (rf/dispatch [:athens.features.sync.impl.events/connected])
            (rf/dispatch (change-of event))
            (is (nil? (outage)))
            (is (= [true false] @notices))
            (is (= 1 @back)))
          (testing "and a short one says nothing"
            (lose!)
            (let [short-outage (outage)]
              (rf/dispatch [:athens.features.sync.impl.events/connected])
              (rf/dispatch [:athens.features.sync.impl.events/still-offline short-outage])
              (is (= [true false false] @notices))
              (is (= 1 @back)))))))))


(deftest an-edit-made-offline-that-can-never-be-sent-is-refused-later
  (let [large (common-events/build-atomic-event
                (atomic-ops/make-block-save-op "b1" (apply str (repeat 2000000 "x"))))
        small (common-events/build-atomic-event (atomic-ops/make-block-save-op "b1" "x"))]
    (is (= [large] (client/accept-edits! [small large])))))


(defn- graph-from-server!
  "The whole graph `db` of the server comes, as after a restart."
  [db seq]
  (rf/dispatch-sync [:athens.features.sync.impl.events/graph-received {:records (records/all db) :log-id "log" :seq seq}]))


(deftest edits-from-before-the-page-was-loaded
  (let [server @db/dsdb
        event  (common-events/build-atomic-event (atomic-ops/make-block-save-op "b1" "written before"))]
    (d/reset-conn! db/dsdb common-db/empty-db)
    (swap! rf-db/app-db dissoc :remote/position)
    (run-test-sync
      (rf/reg-event-fx :athens.features.sync.impl.events/connect (fn [_ _] nil))
      (swap! rf-db/app-db assoc :remote/reading-kept-edits :this)
      (rf/dispatch [:athens.features.sync.impl.events/kept-edits-read :this {} [event]])
      (graph-from-server! server 7)
      (testing "are on the graph that comes, and wait for their answer"
        (is (= "written before" (block-string "b1")))
        (is (= 1 (pending-count))))
      (testing "and wait no more when the server had them already"
        (rf/dispatch [:athens.features.sync.impl.events/event-accepted (common-events/build-event-accepted (:event/id event) 5)])
        (is (= 0 (pending-count)))))))


(deftest edits-from-before-have-no-name-of-their-author
  ;; The server refuses one with another name than the account has now.
  (run-test-sync
    (rf/reg-event-fx :athens.features.sync.impl.events/connect (fn [_ _] nil))
    (swap! rf-db/app-db assoc :remote/reading-kept-edits :this)
    (rf/dispatch [:athens.features.sync.impl.events/kept-edits-read :this {} [(-> (common-events/build-atomic-event (atomic-ops/make-block-save-op "b1" "x"))
                                                                                  (common-events/add-presence "Old name"))]])
    (is (= [nil] (map :event/presence-id (own-edits/events (:remote/own-edits @rf-db/app-db)))))))


(deftest who-logs-out-is-asked-about-unsent-edits
  (async done
         (let [event   (common-events/build-atomic-event (atomic-ops/make-block-save-op "b1" "x"))
               owner   "ann http://here"
               asked   (atom [])
               went    (atom 0)
               confirm js/window.confirm
               ask     (fn [answer]
                         (set! js/window.confirm #(do (swap! asked conj %) answer))
                         (rf/dispatch-sync (sync/log-out [::went]))
                         (js/Promise. (fn [resolve] (js/setTimeout resolve 100))))]
           (rf/reg-event-fx ::went (fn [_ _] (swap! went inc) nil))
           (swap! rf-db/app-db #(-> % (session/account-changed {:user/uid "ann"}) (assoc :selected-db {:url "http://here"})))
           (-> (ask false)
               (.then #(do (is (= [0 1] [(count @asked) @went]) "nothing to lose")
                           (kept-edits/read owner)))
               ;; Left there by another tab: this one does not have it.
               (.then #(do (kept-edits/keep-only! owner [event])
                           (kept-edits/let-go!)
                           (ask false)))
               (.then #(do (is (= [1 1] [(count @asked) @went]))
                           (is (re-find #"\(1\)" (first @asked)) "says how many")
                           (ask true)))
               (.then #(is (= [2 2] [(count @asked) @went])))
               (.then #(kept-edits/forget-all! owner))
               (.finally #(do (set! js/window.confirm confirm)
                              (done)))))))


(defn- saved-by-server
  [db event]
  (:db (atomic-resolver/apply-event db event)))


(defn- after-undo
  "The text of the block once our last edit is undone."
  []
  (let [[[before event]] (undo/pop-undo @rf-db/app-db)
        undo             (undo-resolver/build-undo-event @db/dsdb before event)]
    (:block/string (d/entity (saved-by-server @db/dsdb undo) [:block/uid "b1"]))))


(deftest undo-of-an-edit-that-was-saved-before-its-answer-came
  ;; The connection was lost in between, and the server sent the whole graph.
  (let [theirs (common-events/build-atomic-event (atomic-ops/make-block-save-op "b1" "theirs"))
        start  @db/dsdb
        app-db @rf-db/app-db]
    (doseq [[case graphs answer expected]
            [["ours came next"
              (fn [first-edit ours] [[(-> start (saved-by-server first-edit) (saved-by-server ours)) 2]])
              2 "first"]
             ["someone else's came before it, and we saw that"
              (fn [first-edit ours]
                [[(-> start (saved-by-server first-edit) (saved-by-server theirs)) 2]
                 [(-> start (saved-by-server first-edit) (saved-by-server theirs) (saved-by-server ours)) 3]])
              3 "theirs"]
             ["someone else's came before it, and we did not see that"
              (fn [first-edit ours]
                [[(-> start (saved-by-server first-edit) (saved-by-server theirs) (saved-by-server ours)) 3]])
              3 "ours"]]]
      (testing case
        (let [first-edit (edit! (atomic-ops/make-block-save-op "b1" "first"))
              ours       (edit! (atomic-ops/make-block-save-op "b1" "ours"))
              [graph & more] (graphs first-edit ours)]
          (apply graph-from-server! graph)
          (rf/dispatch-sync [:athens.features.sync.impl.events/event-accepted (common-events/build-event-accepted (:event/id first-edit) 1)])
          (run! #(apply graph-from-server! %) more)
          (rf/dispatch-sync [:athens.features.sync.impl.events/event-accepted (common-events/build-event-accepted (:event/id ours) answer)])
          (is (= "ours" (block-string "b1")))
          (is (= expected (after-undo)))
          (is (empty? (:remote/graphs-before @rf-db/app-db)))))
      (d/reset-conn! db/dsdb start)
      (reset! rf-db/app-db app-db))))


(deftest undo-of-an-edit-that-was-accepted-before-an-older-one-was-refused
  ;; The server refused the older one, and the connection was lost before we heard it.
  (let [refused (edit! (atomic-ops/make-block-save-op "b1" "refused"))
        ours    (edit! (atomic-ops/make-block-save-op "b1" "ours"))]
    (from-server! ours)
    (reject! refused)
    (is (= "ours" (block-string "b1")))
    (is (= "original" (after-undo)))))


(deftest a-page-of-an-older-version-does-not-say-that-it-will-save
  (let [shown (atom [])]
    (with-redefs [util/toast         #(swap! shown conj (.-id %))
                  util/dismiss-toast (fn [id] (swap! shown (partial filterv (complement #{id}))))]
      (rf/dispatch-sync [:athens.features.sync.impl.events/connection-lost])
      (let [outage (:remote/outage @rf-db/app-db)]
        (rf/dispatch-sync [:athens.features.sync.impl.events/other-version])
        (rf/dispatch-sync [:athens.features.sync.impl.events/still-offline outage]))
      (is (= ["new-version"] @shown)))))


(deftest undo-keeps-what-someone-else-wrote-before-our-edit-arrived
  (doseq [op [(atomic-ops/make-page-remove-op "Page")
              (atomic-ops/make-block-remove-op "b1")
              (atomic-ops/make-block-save-op "b1" "ours")]]
    (testing (:op/type op)
      (let [start  @db/dsdb
            app-db @rf-db/app-db
            ours   (edit! op)]
        (from-server! (common-events/build-atomic-event (atomic-ops/make-block-save-op "b1" "original, and theirs")))
        (from-server! ours)
        (let [[[before event]] (undo/pop-undo @rf-db/app-db)
              undo             (undo-resolver/build-undo-event @db/dsdb before event)]
          (is (= "original, and theirs"
                 (:block/string (d/entity (:db (atomic-resolver/apply-event @db/dsdb undo)) [:block/uid "b1"])))))
        (d/reset-conn! db/dsdb start)
        (reset! rf-db/app-db app-db)))))


(deftest an-answer-in-parts
  (async done
         (let [restore (rf/make-restore-fn)
               server  @db/dsdb
               asked   (atom [])
               near    {:near "b1" :distance 1 :order :nearest}]
           (rf/reg-fx :athens.features.sync.impl.effects/read-part! #(swap! asked conj %))
           (answer! {:near "b1"} server ["b1"] "more")
           (answer! near server ["b1"] "more")
           (js/setTimeout (fn []
                            (testing "is read to its end, but not when it is a guess at what is needed next"
                              (is (= [{:question {:near "b1"} :after "more"}] @asked)))
                            (restore)
                            (done))
                          50))))


(deftest a-page-that-was-deleted-here-while-missing-too-much
  (let [event  (edit! (atomic-ops/make-page-remove-op "Page"))
        server @db/dsdb]
    (rf/dispatch-sync [:athens.features.sync.impl.events/graph-received {:records (records/pages server) :log-id "log" :seq 9}])
    (rf/dispatch-sync [:athens.features.sync.impl.events/event-accepted (assoc event :event/seq 1)])
    (is (nil? (common-db/get-page-uid @db/dsdb "Page")) "does not come back")))


(deftest a-block-that-someone-moves-to-where-nothing-is-here
  (async done
         (let [server  (reduce (fn [db op] (:db (atomic-resolver/apply-event db (common-events/build-atomic-event op)))) @db/dsdb
                               [(atomic-ops/make-page-new-op "Far")
                                (atomic-ops/make-block-new-op "f1" {:page/title "Far" :relation :last})])
               after   (:db (atomic-resolver/apply-event server (common-events/build-atomic-event
                                                                  (atomic-ops/make-block-move-op "b1" {:block/uid "f1" :relation :last}))))
               asked   (atom [])
               offered (atom [])
               restore (rf/make-restore-fn)]
           (rf/dispatch-sync [:athens.features.sync.impl.events/graph-received {:records (records/pages server) :log-id "another log" :seq 1}])
           (answer! {:near (common-db/get-page-uid server "Page")} server ["b1"])
           (graph/on-missing! #(swap! asked conj %))
           (rf/reg-fx :athens.features.sync.impl.events/show-unsaved-text! #(swap! offered conj %))
           (swap! rf-db/app-db assoc :editing/uid "b1")
           (rf/dispatch-sync [:athens.features.sync.impl.events/apply-change {:put (mapv #(records/of after %) ["b1" "f1"]) :remove [] :id (random-uuid) :seq 2}])
           (is (nil? (block-string "b1")))
           (rf/dispatch-sync [:block/save {:uid "b1" :string "typed meanwhile"}])
           (js/setTimeout
             (fn []
               (is (= [{:near "b1"}] @asked))
               (answer! {:near "b1"} after ["f1" "b1"])
               (js/setTimeout (fn []
                                (is (= ["typed meanwhile" []] [(block-string "b1") @offered]) "is saved where it is now")
                                (graph/on-missing! (constantly false))
                                (restore)
                                (done))
                              50))
             50))))


(deftest a-question-that-the-server-refuses
  (let [id    (random-uuid)
        asked (atom [])
        said  (atom [])]
    (rf/dispatch-sync [:athens.features.sync.impl.events/graph-received {:records (records/pages @db/dsdb) :log-id "another log" :seq 1}])
    (graph/on-missing! #(do (swap! asked conj %) true))
    (graph/when-here! [[:page "Page"]] #(swap! said conj :here) #(swap! said conj :not-here))
    (rf/dispatch-sync [:athens.features.sync.impl.events/reading id (first @asked)])
    (rf/dispatch-sync [:athens.features.sync.impl.events/edit-refused (common-events/build-event-rejected id "No" {})])
    (testing "is not waited for, and can be asked again"
      (is (= [:not-here] @said))
      (is (empty? (:remote/reading @rf-db/app-db)))
      (graph/when-here! [[:page "Page"]] (constantly nil) (constantly nil))
      (is (= 2 (count @asked))))
    (graph/on-missing! (constantly false))))


(deftest undo-of-an-edit-of-a-block-that-went-elsewhere
  (async done
         (let [server  (reduce saved-by-server @db/dsdb
                               (map common-events/build-atomic-event
                                    [(atomic-ops/make-page-new-op "Far")
                                     (atomic-ops/make-block-new-op "f1" {:page/title "Far" :relation :last})]))
               asked   (atom [])
               was     (block-string "b1")
               restore (rf/make-restore-fn)]
           (rf/dispatch-sync [:athens.features.sync.impl.events/graph-received {:records (records/pages server) :log-id "another log" :seq 1}])
           (answer! {:near (common-db/get-page-uid server "Page")} server ["b1" "b2"])
           (graph/on-missing! #(swap! asked conj %))
           (let [ours   (edit! (atomic-ops/make-block-save-op "b1" "ours"))
                 server (saved-by-server server ours)
                 after  (saved-by-server server (common-events/build-atomic-event
                                                  (atomic-ops/make-block-move-op "b1" {:block/uid "f1" :relation :last})))]
             (rf/dispatch-sync [:athens.features.sync.impl.events/apply-change {:put [(records/of server "b1")] :remove [] :id (:event/id ours) :seq 2}])
             (rf/dispatch-sync [:athens.features.sync.impl.events/apply-change {:put (mapv #(records/of after %) ["b1" "f1"]) :remove [] :id (random-uuid) :seq 3}])
             (rf/dispatch-sync [:undo])
             (is (= [{:near "b1"}] @asked) "asks for the block")
             (is (= 1 (undo/count-undo @rf-db/app-db)))
             (answer! {:near "b1"} after ["f1" "b1"])
             (js/setTimeout (fn []
                              (is (= was (block-string "b1")) "and is made where it is now")
                              (is (zero? (undo/count-undo @rf-db/app-db)))
                              (graph/on-missing! (constantly false))
                              (restore)
                              (done))
                            50)))))


(defn- server-with
  [& ops]
  (reduce (fn [db op] (:db (atomic-resolver/apply-event db (common-events/build-atomic-event op)))) common-db/empty-db ops))


(deftest two-people-on-one-empty-page
  (let [server (server-with (atomic-ops/make-page-new-op "Empty"))]
    (rf/dispatch-sync [:athens.features.sync.impl.events/graph-received {:records (records/pages server) :log-id "another log" :seq 1}])
    (let [mine (edit! (atomic-ops/make-block-new-op "mine" {:page/title "Empty" :relation :first}))]
      (from-server! (common-events/build-atomic-event (atomic-ops/make-block-new-op "theirs" {:page/title "Empty" :relation :first})))
      (from-server! mine)
      (is (= #{"mine" "theirs"} (set (common-db/get-children-uids @db/dsdb [:node/title "Empty"])))
          "have both blocks"))))


(deftest a-long-answer
  (let [uids     (map #(str "n" %) (range 8))
        server   (apply server-with (atomic-ops/make-page-new-op "Long")
                        (map #(atomic-ops/make-block-new-op % {:page/title "Long" :relation :last}) uids))
        question {:near (common-db/get-page-uid server "Long")}
        here     #(count (filter (fn [uid] (records/of @db/dsdb uid)) uids))
        start!   #(rf/dispatch-sync [:athens.features.sync.impl.events/graph-received {:records (records/pages server) :log-id (str "log " (random-uuid)) :seq 1}])
        restore  (rf/make-restore-fn)]
    (rf/reg-event-db :athens.features.sync.impl.events/read-part (fn [db _] db))
    (testing "goes into the graph in fewer and larger pieces than it comes in"
      (start!)
      (is (= [1 2 2 4 4 4 4 8]
             (vec (for [uid uids]
                    (do (answer! question server [uid] (when (not= "n7" uid) uid))
                        (here))))))
      (is (empty? (:remote/waiting @rf-db/app-db))))
    (testing "is in the graph before what comes after it"
      (start!)
      (doseq [uid (take 3 uids)]
        (answer! question server [uid] uid))
      (is (= 2 (here)))
      (rf/dispatch-sync [:athens.features.sync.impl.events/apply-change (assoc (records/changed server
                                                                                                (:db (atomic-resolver/apply-event server (common-events/build-atomic-event (atomic-ops/make-block-save-op "n2" "theirs"))))
                                                                                                [])
                                                                               :put [(assoc (records/of server "n2") :block/string "theirs")] :id (random-uuid) :seq 2)])
      (is (= [3 "theirs"] [(here) (block-string "n2")])))
    (testing "of which the rest is refused is in the graph as far as it came"
      (start!)
      (doseq [uid (take 3 uids)]
        (answer! question server [uid] uid))
      (let [id (random-uuid)]
        (rf/dispatch-sync [:athens.features.sync.impl.events/reading id question])
        (rf/dispatch-sync [:athens.features.sync.impl.events/edit-refused (common-events/build-event-rejected id "Not now" {})]))
      (is (= [3 nil] [(here) (get-in @rf-db/app-db [:remote/waiting question])])))
    (restore)))


(deftest text-that-is-typed-while-another-log-comes
  (async done
         (let [server  @db/dsdb
               offered (atom [])
               restore (rf/make-restore-fn)
               comes!  (fn [server text]
                         (swap! rf-db/app-db assoc :editing/uid "b1")
                         (rf/dispatch-sync [:athens.features.sync.impl.events/graph-received {:records (records/pages server) :log-id (str (random-uuid)) :seq 1}])
                         (rf/dispatch-sync (sync/late-save "b1" text))
                         (answer! {:near "b1"} server ["b1"]))]
           (rf/reg-fx :athens.features.sync.impl.events/show-unsaved-text! #(swap! offered conj (:text %)))
           (graph/on-missing! (constantly true))
           (comes! server "typed meanwhile")
           (js/setTimeout
             (fn []
               (is (= ["typed meanwhile" []] [(block-string "b1") @offered]) "is saved when the block is in the new graph")
               (comes! (server-with (atomic-ops/make-page-new-op "Other")) "and more")
               (js/setTimeout (fn []
                                (is (= ["and more"] @offered) "and offered when it is not")
                                (graph/on-missing! (constantly false))
                                (restore)
                                (done))
                              100))
             100))))
