(ns athens.features.notifications.core-test
  "What notifications promise. Uses only their public functions. The property
  names and strings written out here are what is saved in people's graphs."
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.graph.atomic    :as atomic-ops]
    [athens.common-events.graph.ops       :as graph-ops]
    [athens.common-events.resolver.atomic :as atomic-resolver]
    [athens.db                            :as db]
    [athens.features.graph.core           :as graph]
    [athens.features.notifications.core   :as notifications]
    [athens.features.session.core         :as session]
    [athens.subs]
    [cljs.test                            :refer-macros [deftest is testing use-fixtures]]
    [datascript.core                      :as d]
    [day8.re-frame.test                   :refer-macros [run-test-sync]]
    [re-frame.core                        :as rf]
    [re-frame.db                          :as rf-db]
    [reagent.core                         :as r]))


(def ^:private saved-graph (atom nil))


;; Uids like the app's own.
(def ^:private mention "a1f3c9e20")
(def ^:private parent "b7d240a18")
(def ^:private other "c05e8b6d4")


(defn- edit-graph!
  [op]
  (atomic-resolver/resolve-transact! db/dsdb (common-events/build-atomic-event op)))


(use-fixtures :each
  {:before (fn []
             (reset! saved-graph @db/dsdb)
             (d/reset-conn! db/dsdb @(common-db/create-conn))
             (graph/follow!)
             (edit-graph! (atomic-ops/make-page-new-op "Notes"))
             (doseq [[uid text] [[mention "ask bob about this"]
                                 [parent "Standup notes"]
                                 [other "another thought"]]]
               (edit-graph! (atomic-ops/make-block-new-op uid {:page/title "Notes" :relation :last}))
               (edit-graph! (graph-ops/build-block-save-op @db/dsdb uid text))))
   :after  (fn []
             (graph/pause!)
             (d/reset-conn! db/dsdb @saved-graph))})


(defn- signed-in
  [display-name]
  (-> {}
      (session/parts-changed {:notifications true})
      (session/account-changed {:user/display-name display-name})))


(defn- as
  "What `display-name` gets from `ask`."
  [display-name ask]
  (let [before @rf-db/app-db]
    (reset! rf-db/app-db (signed-in display-name))
    (let [answer (ask)]
      (reset! rf-db/app-db before)
      answer)))


(defn- inbox-of
  [display-name]
  (as display-name notifications/my-notifications))


(defn- ops
  "What alice mentioning bob leads to, with `changes`."
  [changes]
  (notifications/notification-ops
    (merge {:db          @db/dsdb
            :app-db      (signed-in "alice")
            :type        :mention
            :recipients  ["[[@bob]]"]
            :trigger-uid mention
            :parent-uid  parent
            :body        "hey [[@bob]]"}
           changes)))


(defn- tell!
  "Applies those ops and returns how many there were."
  [& {:as changes}]
  (let [made (ops changes)]
    (run! edit-graph! made)
    (count made)))


(defn- following
  "Every answer a view gets from `ask`, before and after `change!`."
  [ask change!]
  (let [answers (atom [])
        view    (r/track! #(swap! answers conj (ask)))]
    (change!)
    (r/flush)
    (r/dispose! view)
    @answers))


(defn- saved
  "A saved property of bob's newest notification."
  [property]
  (get (common-db/get-block-property-document
         @db/dsdb [:block/uid (:uid (first (inbox-of "bob")))])
       property))


(defn- save!
  [property value]
  (edit-graph! (graph-ops/build-block-save-op @db/dsdb (:block/uid (saved property)) value)))


(deftest telling-someone
  (testing "makes one notification for each of them, once"
    (is (= 2 (tell! :recipients ["[[@bob]]" "[[@carol]]" "[[@bob]]"])))
    (doseq [who ["bob" "carol"]]
      (is (= [["alice" mention]] (map (juxt :author :trigger-uid) (inbox-of who)))))))


;; Without a connection, see impl/telling_test.
(deftest telling-someone-by-event
  (run-test-sync
    (rf/reg-fx :athens.features.sync.impl.effects/send! (constantly nil))
    (reset! rf-db/app-db (assoc (signed-in "alice") :remote/position {:log-id "log" :seq 0}))
    (is (true? (notifications/all-here? "[[@bob]]")) "as the browser has the whole graph")
    (rf/dispatch (notifications/notify {:type        :mention
                                        :recipients  ["[[@bob]]" "[[@alice]]"]
                                        :trigger-uid other
                                        :parent-uid  other}))
    (is (empty? (inbox-of "bob")) "not of a mention that is not in the text")
    (rf/dispatch (notifications/notify {:type        :assigned
                                        :recipients  ["[[@bob]]" "[[@alice]]"]
                                        :trigger-uid other
                                        :parent-uid  other}))
    (is (= ["another thought"] (map :body (inbox-of "bob"))) "has the text of the block")
    (is (empty? (inbox-of "alice")))
    (testing "leaves nobody to tell later"
      (rf/dispatch notifications/notify-remembered)
      (rf/dispatch (notifications/forget-remembered "u1"))
      (is (= 1 (count (inbox-of "bob")))))))


(deftest nobody-to-tell
  (testing "makes nothing without recipients"
    (is (empty? (ops {:recipients []})))
    (is (empty? (ops {:recipients nil}))))
  (testing "makes nothing for a recipient that is not one link"
    (is (empty? (ops {:recipients ["[[@bob]] and [[@carol]]"]})))
    (is (empty? (ops {:recipients ["bob"]}))))
  (testing "makes nothing about your own action"
    (is (empty? (ops {:recipients ["[[@alice]]"]})))
    (is (empty? (ops {:recipients ["alice"]}))))
  (testing "makes nothing while the instance has notifications off"
    (is (empty? (ops {:app-db (session/parts-changed (signed-in "alice") {:notifications false})}))))
  (testing "makes nothing when nobody is signed in"
    (is (empty? (ops {:app-db (session/logged-out (signed-in "alice"))}))))
  (testing "makes nothing for a type that is never saved"
    (is (empty? (ops {:type :due}))))
  (testing "makes nothing about no block"
    (is (empty? (ops {:trigger-uid nil})))))


(deftest telling-someone-again
  (tell!)
  (testing "with the same type about the same block does nothing"
    (is (zero? (tell!)))
    (is (= 1 (count (inbox-of "bob")))))
  (testing "with another type about the same block tells them"
    (is (= 1 (tell! :type :comment))))
  (testing "about another block tells them"
    (is (= 1 (tell! :trigger-uid other)))
    (is (= 3 (count (inbox-of "bob")))))
  (testing "after they archived it tells them"
    (save! "athens/notification/is-archived" "true")
    (is (= 1 (tell! :trigger-uid other)))
    (is (= 4 (count (inbox-of "bob"))))))


(deftest what-is-saved
  (tell!)
  (testing "keeps the names and strings of earlier versions"
    (is (= "[[athens/notification]]" (:block/string (saved ":entity/type"))))
    (is (= "[[athens/notification/type/mention]]" (:block/string (saved "athens/notification/type"))))
    (is (= "((a1f3c9e20))" (:block/string (saved "athens/notification/trigger"))))
    (is (= "((b7d240a18))" (:block/string (saved "athens/notification/trigger/parent"))))
    (is (= "[[@alice]]" (:block/string (saved "athens/notification/trigger/author"))))
    (is (= "hey [[@bob]]" (:block/string (saved "athens/notification/body"))))
    (is (= "athens/notification/type/mention|a1f3c9e20" (:block/string (saved "athens/notification/dedupe-key"))))
    (is (= "false" (:block/string (saved "athens/notification/is-read"))))
    (is (= "false" (:block/string (saved "athens/notification/is-archived")))))
  (testing "keeps each type under its own string"
    (tell! :type :comment)
    (is (= "[[athens/notification/type/comment]]" (:block/string (saved "athens/notification/type"))))
    (tell! :type :assigned)
    (is (= "[[athens/notification/type/task/assigned/to]]" (:block/string (saved "athens/notification/type"))))))


(deftest my-own-notifications
  (testing "are none before anyone tells me anything"
    (is (= [] (inbox-of "bob"))))
  (testing "are followed by a view"
    (reset! rf-db/app-db (signed-in "bob"))
    (is (= [0 1] (following #(count (notifications/my-notifications)) tell!)))
    (reset! rf-db/app-db {}))
  (testing "are none when nobody is signed in"
    (is (= [] (as nil notifications/my-notifications))))
  (testing "are records of what happened"
    (is (= {:type          :mention
            :unknown-type? false
            :read?         false
            :archived?     false
            :author        "alice"
            :body          "hey [[@bob]]"
            :trigger-uid   mention
            :parent-uid    parent
            :parent-title  "Standup notes"
            :deleted?      false}
           (dissoc (first (inbox-of "bob")) :uid :created-ts)))
    (is (string? (:uid (first (inbox-of "bob")))))
    (is (number? (:created-ts (first (inbox-of "bob"))))))
  (testing "are newest first"
    (tell! :trigger-uid other)
    (is (= [other mention] (map :trigger-uid (inbox-of "bob")))))
  (testing "include the archived and the read ones"
    (save! "athens/notification/is-archived" "true")
    (save! "athens/notification/is-read" "true")
    (is (= [true false] (map :archived? (inbox-of "bob"))))
    (is (= [true false] (map :read? (inbox-of "bob"))))))


(deftest a-notification-with-two-links-in-a-property
  (tell!)
  (save! "athens/notification/trigger/author" "[[@alice]] and [[@carol]]")
  (save! "athens/notification/trigger" "((a1f3c9e20)) and ((c05e8b6d4))")
  (save! "athens/notification/trigger/parent" "((b7d240a18)) ((c05e8b6d4))")
  (testing "shows the author as written and reads no block out of the two"
    (let [record (first (inbox-of "bob"))]
      (is (= "[[@alice]] and [[@carol]]" (:author record)))
      (is (nil? (:trigger-uid record)))
      (is (nil? (:parent-uid record)))
      (is (true? (:deleted? record))))))


(deftest a-notification-about-a-deleted-block
  (tell!)
  (edit-graph! (graph-ops/build-block-remove-op @db/dsdb mention))
  (testing "keeps its text and says the block is gone"
    (let [record (first (inbox-of "bob"))]
      (is (= "hey [[@bob]]" (:body record)))
      (is (true? (:deleted? record))))))


(deftest the-block-that-a-notification-is-about
  (tell!)
  (reset! rf-db/app-db (signed-in "bob"))
  (testing "gives a view the new text of the block to open"
    (is (= ["Standup notes" "Daily notes"]
           (following #(:parent-title (first (notifications/my-notifications)))
                      #(edit-graph! (graph-ops/build-block-save-op @db/dsdb parent "Daily notes"))))))
  (testing "tells a view when the block is deleted"
    (is (= [false true]
           (following #(:deleted? (first (notifications/my-notifications)))
                      #(edit-graph! (graph-ops/build-block-remove-op @db/dsdb mention))))))
  (testing "says that a block is gone when there never was one, until it is made"
    (tell! :trigger-uid "later0001")
    (is (= [true false]
           (following #(:deleted? (first (notifications/my-notifications)))
                      #(edit-graph! (atomic-ops/make-block-new-op "later0001" {:page/title "Notes" :relation :last}))))))
  (reset! rf-db/app-db {}))


(deftest a-notification-of-a-type-not-known-here
  (tell!)
  (save! "athens/notification/type" "[[athens/notification/type/task/assigned/by]]")
  (testing "says so"
    (let [record (first (inbox-of "bob"))]
      (is (nil? (:type record)))
      (is (true? (:unknown-type? record))))))


(defn- with-switches
  "Runs `check` in a browser where nobody has touched a switch and whose answer
  to a permission question is `permission`. `check` gets the count of questions."
  [permission check]
  (let [browser js/window.Notification
        asked   (atom 0)]
    (run-test-sync
      (reset! rf-db/app-db {})
      (set! js/window.Notification #js {:permission        permission
                                        :requestPermission #(swap! asked inc)})
      (try
        (check asked)
        (finally (set! js/window.Notification browser))))))


(defn- switched
  [group]
  (into {} (map (juxt :id :on?)) (group (notifications/preferences))))


(deftest the-switches
  (with-switches "default"
    (fn [_]
      (testing "are the types that are saved, then the ways of telling, in order"
        (is (= {:types    [{:id :mention :label "Mentions" :on? true}
                           {:id :comment :label "Comments" :on? true}
                           {:id :assigned :label "Assignments" :on? true}]
                :channels [{:id :toast :label "Show a toast" :on? true :blocked? false}
                           {:id :os :label "Browser notifications when the tab is hidden" :on? false :blocked? false}]}
               (notifications/preferences)))))))


(deftest a-browser-that-refuses
  (with-switches "denied"
    (fn [_]
      (testing "blocks its own notifications and nothing else"
        (is (= [false true] (map :blocked? (:channels (notifications/preferences)))))))))


(deftest setting-a-switch
  (with-switches "default"
    (fn [asked]
      (testing "is followed by a view"
        (is (= [true false]
               (following #(:mention (switched :types))
                          (fn [] (notifications/set-preference! :mention false)))))
        (notifications/set-preference! :mention true))
      (testing "turns that one off and on"
        (notifications/set-preference! :comment false)
        (notifications/set-preference! :toast false)
        (is (= {:mention true :comment false :assigned true} (switched :types)))
        (is (= {:toast false :os false} (switched :channels)))
        (notifications/set-preference! :comment true)
        (is (= {:mention true :comment true :assigned true} (switched :types)))
        (is (= {:toast false :os false} (switched :channels))))
      (testing "keeps it under the names of earlier versions"
        (notifications/set-preference! :assigned false)
        (is (= {:types {:mentions true :comments true :assignments false} :toast false}
               (get-in @rf-db/app-db [:athens/persist :settings :notifications]))))
      (testing "asks the browser only when its own notifications are turned on"
        (notifications/set-preference! :os false)
        (is (zero? @asked))
        (notifications/set-preference! :os true)
        (is (= 1 @asked))
        (is (true? (:os (switched :channels))))))))


(deftest notification-data-on-a-page
  (testing "is kept under one property"
    (is (true? (notifications/internal-property? "athens/inbox")))
    (is (false? (notifications/internal-property? "athens/inbox/archive")))
    (is (false? (notifications/internal-property? "athens/notification/type")))
    (is (false? (notifications/internal-property? "inbox")))))


(defn- unread-of
  [display-name]
  (as display-name notifications/unread-count))


(defn- tell-twice!
  "Bob gets a mention, then a comment, which is the newest."
  []
  (tell!)
  (tell! :type :comment :trigger-uid other))


(deftest the-unread-count
  (testing "is zero before anyone tells me anything"
    (is (= 0 (unread-of "bob"))))
  (testing "is followed by a view"
    (reset! rf-db/app-db (signed-in "bob"))
    (is (= [0 1] (following notifications/unread-count tell!)))
    (reset! rf-db/app-db {}))
  (testing "is how many of mine I have not read"
    (tell! :type :comment :trigger-uid other)
    (is (= 2 (unread-of "bob")))
    (is (= 0 (unread-of "alice"))))
  (testing "is zero when nobody is signed in"
    (is (= 0 (as nil notifications/unread-count))))
  (testing "leaves out the read ones"
    (save! "athens/notification/is-read" "true")
    (is (= 1 (unread-of "bob")))))


(deftest an-archived-notification
  (tell-twice!)
  (save! "athens/notification/is-archived" "true")
  (testing "is not counted, though unread"
    (is (= 1 (unread-of "bob")))))


(deftest a-type-not-known-here
  (tell-twice!)
  (save! "athens/notification/type" "[[athens/notification/type/task/assigned/by]]")
  (testing "is not counted"
    (is (= 1 (unread-of "bob")))))


(deftest a-muted-type
  (tell-twice!)
  (run-test-sync
    (reset! rf-db/app-db (signed-in "bob"))
    (testing "is not counted"
      (notifications/set-preference! :comment false)
      (is (= 1 (notifications/unread-count)))
      (is (= 2 (count (notifications/my-notifications)))))
    (testing "is counted again once turned on"
      (notifications/set-preference! :comment true)
      (is (= 2 (notifications/unread-count))))))


(deftest counting-only-when-something-changed
  (tell-twice!)
  (run-test-sync
    (reset! rf-db/app-db (signed-in "bob"))
    (testing "a view stays as it is while other state changes"
      (is (= [2] (following notifications/unread-count
                            #(swap! rf-db/app-db assoc :mouse/down? true)))))
    (testing "a view follows a switch"
      (is (= [2 1] (following notifications/unread-count
                              #(notifications/set-preference! :comment false)))))))


(deftest switched-on-for-the-instance
  (testing "a view follows the instance setting"
    (run-test-sync
      (reset! rf-db/app-db (session/parts-changed {} {:notifications true}))
      (is (= [true false]
             (following notifications/enabled?
                        #(reset! rf-db/app-db (session/parts-changed {} {:notifications false}))))))))


(deftest the-full-screen-list
  (testing "starts closed, and a view follows it"
    (run-test-sync
      (reset! rf-db/app-db {})
      (is (= [false true] (following notifications/panel-open? #(notifications/set-panel-open! true))))
      (is (= [true false] (following notifications/panel-open? #(notifications/set-panel-open! false)))))))


(deftest the-button-that-opens-them
  (testing "says how many are unread"
    (is (= "Notifications, 3 unread" (notifications/button-name 3)))
    (is (= "Notifications" (notifications/button-name 0)))))


(deftest labelling-the-badge
  (testing "shows nothing for zero"
    (is (nil? (notifications/unread-label 0))))
  (testing "shows the number up to 99"
    (is (= "1" (notifications/unread-label 1)))
    (is (= "99" (notifications/unread-label 99))))
  (testing "shows 99+ above that"
    (is (= "99+" (notifications/unread-label 100)))))
