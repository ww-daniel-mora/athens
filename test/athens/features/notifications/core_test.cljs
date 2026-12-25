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
    [athens.features.notifications.core   :as notifications]
    [athens.reactive                      :as reactive]
    [athens.subs]
    [cljs.test                            :refer-macros [deftest is testing use-fixtures]]
    [datascript.core                      :as d]
    [day8.re-frame.test                   :refer-macros [run-test-sync]]
    [re-frame.db                          :as rf-db]))


(def ^:private saved-graph (atom nil))


(defn- edit-graph!
  [op]
  (atomic-resolver/resolve-transact! db/dsdb (common-events/build-atomic-event op)))


(use-fixtures :each
  {:before (fn []
             (reset! saved-graph @db/dsdb)
             (d/reset-conn! db/dsdb @(common-db/create-conn))
             (reactive/watch!)
             (doseq [op [(atomic-ops/make-page-new-op "Notes")
                         (atomic-ops/make-block-new-op "one" {:page/title "Notes" :relation :last})
                         (atomic-ops/make-block-new-op "two" {:page/title "Notes" :relation :last})]]
               (edit-graph! op)))
   :after  (fn []
             (reactive/unwatch!)
             (d/reset-conn! db/dsdb @saved-graph))})


(defn- signed-in
  [display-name]
  {:auth/instance-features {:notifications true}
   :auth/current-user      {:user/display-name display-name}})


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
  "What alice mentioning bob in block \"one\" leads to, with `changes`."
  [changes]
  (notifications/notification-ops
    (merge {:db          @db/dsdb
            :app-db      (signed-in "alice")
            :type        :mention
            :actor       "alice"
            :recipients  ["[[@bob]]"]
            :trigger-uid "one"
            :parent-uid  "one"
            :body        "hey [[@bob]]"}
           changes)))


(defn- tell!
  "Applies those ops and returns how many there were."
  [& {:as changes}]
  (let [made (ops changes)]
    (run! edit-graph! made)
    (count made)))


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
    (is (= 1 (count (inbox-of "bob"))))
    (is (= 1 (count (inbox-of "carol"))))))


(deftest nobody-to-tell
  (testing "makes nothing without recipients"
    (is (empty? (ops {:recipients []}))))
  (testing "makes nothing about your own action"
    (is (empty? (ops {:recipients ["[[@alice]]"]})))
    (is (empty? (ops {:recipients ["alice"]}))))
  (testing "makes nothing while the instance has notifications off"
    (is (empty? (ops {:app-db (assoc (signed-in "alice") :auth/instance-features {:notifications false})}))))
  (testing "makes nothing for a type that is never saved"
    (is (empty? (ops {:type :due}))))
  (testing "makes nothing about no block"
    (is (empty? (ops {:trigger-uid nil})))))


(deftest telling-someone-again
  (tell!)
  (testing "about the same block does nothing"
    (is (zero? (tell!)))
    (is (= 1 (count (inbox-of "bob")))))
  (testing "about another block tells them"
    (is (= 1 (tell! :trigger-uid "two")))
    (is (= 2 (count (inbox-of "bob")))))
  (testing "after they archived it tells them"
    (save! "athens/notification/is-archived" "true")
    (is (= 1 (tell! :trigger-uid "two")))
    (is (= 3 (count (inbox-of "bob"))))))


(deftest what-is-saved
  (tell!)
  (testing "keeps the names and strings of earlier versions"
    (is (= "[[athens/notification]]" (:block/string (saved ":entity/type"))))
    (is (= "[[athens/notification/type/mention]]" (:block/string (saved "athens/notification/type"))))
    (is (= "((one))" (:block/string (saved "athens/notification/trigger"))))
    (is (= "((one))" (:block/string (saved "athens/notification/trigger/parent"))))
    (is (= "[[@alice]]" (:block/string (saved "athens/notification/trigger/author"))))
    (is (= "hey [[@bob]]" (:block/string (saved "athens/notification/body"))))
    (is (= "athens/notification/type/mention|one" (:block/string (saved "athens/notification/dedupe-key"))))
    (is (= "false" (:block/string (saved "athens/notification/is-read"))))
    (is (= "false" (:block/string (saved "athens/notification/is-archived")))))
  (testing "keeps each type under its own string"
    (tell! :type :comment :trigger-uid "two")
    (is (= "[[athens/notification/type/comment]]" (:block/string (saved "athens/notification/type"))))
    (tell! :type :assigned :trigger-uid "three")
    (is (= "[[athens/notification/type/task/assigned/to]]" (:block/string (saved "athens/notification/type"))))))


(deftest my-own-notifications
  (testing "are none before anyone tells me anything"
    (is (= [] (inbox-of "bob"))))
  (testing "are none when nobody is signed in"
    (tell!)
    (is (= [] (as nil notifications/my-notifications))))
  (testing "are records of what happened"
    (is (= {:type          :mention
            :unknown-type? false
            :read?         false
            :archived?     false
            :author        "alice"
            :body          "hey [[@bob]]"
            :trigger-uid   "one"
            :parent-uid    "one"
            :parent-title  ""
            :deleted?      false}
           (dissoc (first (inbox-of "bob")) :uid :created-ts)))
    (is (number? (:created-ts (first (inbox-of "bob"))))))
  (testing "are newest first"
    (tell! :trigger-uid "two")
    (is (= ["two" "one"] (map :trigger-uid (inbox-of "bob")))))
  (testing "include the archived ones"
    (save! "athens/notification/is-archived" "true")
    (save! "athens/notification/is-read" "true")
    (is (= [true false] (map :archived? (inbox-of "bob"))))
    (is (= [true false] (map :read? (inbox-of "bob"))))))


(deftest a-notification-about-a-deleted-block
  (tell! :parent-uid "two")
  (edit-graph! (graph-ops/build-block-remove-op @db/dsdb "one"))
  (testing "keeps its text and says the block is gone"
    (let [record (first (inbox-of "bob"))]
      (is (= "hey [[@bob]]" (:body record)))
      (is (true? (:deleted? record))))))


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
      (testing "turns that one off and on"
        (notifications/set-preference! :comment false)
        (notifications/set-preference! :toast false)
        (is (= {:mention true :comment false :assigned true} (switched :types)))
        (is (= {:toast false :os false} (switched :channels)))
        (notifications/set-preference! :comment true)
        (is (true? (:comment (switched :types)))))
      (testing "keeps it under the names of earlier versions"
        (notifications/set-preference! :assigned false)
        (is (= {:types {:comments true :assignments false} :toast false}
               (get-in @rf-db/app-db [:athens/persist :settings :notifications]))))
      (testing "asks the browser only when its own notifications are turned on"
        (notifications/set-preference! :os false)
        (is (zero? @asked))
        (notifications/set-preference! :os true)
        (is (= 1 @asked))
        (is (true? (:os (switched :channels))))))))


(deftest notification-data-on-a-page
  (testing "is told apart from other properties"
    (is (true? (notifications/internal-property? "athens/inbox")))
    (is (false? (notifications/internal-property? "Tags")))))
