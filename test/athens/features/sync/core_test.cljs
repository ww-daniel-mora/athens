(ns athens.features.sync.core-test
  "What the connection with the server promises. The server is played by this file, as
  the other end of a socket."
  (:require
    [athens.boot]
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.graph.atomic    :as atomic-ops]
    [athens.common-events.resolver.atomic :as atomic-resolver]
    [athens.db                            :as db]
    [athens.events]
    [athens.events.users]
    [athens.events.when-here              :as when-here]
    [athens.features.graph.core           :as graph]
    [athens.features.kept-edits.core      :as kept-edits]
    [athens.features.records.core         :as records]
    [athens.features.session.core         :as session]
    [athens.features.sync.core            :as sync]
    [athens.lib.undo.core                 :as undo]
    [athens.router]
    [athens.self-hosted.presence.events]
    [athens.self-hosted.presence.fx]
    [athens.util                          :as util]
    [cljs.test                            :refer-macros [async deftest is testing use-fixtures]]
    [datascript.core                      :as d]
    [re-frame.core                        :as rf]
    [re-frame.db                          :as rf-db]))


(def ^:private saved (atom nil))


(defn- saved-by-server
  [db event]
  (:db (atomic-resolver/apply-event db event)))


(defn- server-with
  "The graph of a server after these operations."
  [& ops]
  (reduce #(saved-by-server %1 (common-events/build-atomic-event %2)) common-db/empty-db ops))


(defn- block-string
  [uid]
  (:block/string (d/entity @db/dsdb [:block/uid uid])))


(use-fixtures :each
  {:before (fn []
             (reset! saved {:dsdb @db/dsdb :app-db @rf-db/app-db})
             (d/reset-conn! db/dsdb (server-with (atomic-ops/make-page-new-op "Page")
                                                 (atomic-ops/make-block-new-op "b1" {:page/title "Page" :relation :first})
                                                 (atomic-ops/make-block-save-op "b1" "original")))
             (reset! rf-db/app-db (undo/reset {:current-route {:template "/home"}})))
   :after  (fn []
             (graph/forget!)
             (d/reset-conn! db/dsdb (:dsdb @saved))
             (reset! rf-db/app-db (:app-db @saved)))})


;; The server as a socket of its own

;; `:sockets` are those the browser opened, `:sent` what came over them, `:healthy?` what
;; the health check finds.
(def ^:private net (atom nil))


(defn- fake-socket
  [url]
  (let [listeners (atom {})
        socket    #js {:url url :readyState 0}
        fire!     (fn [kind event] (when-let [f (get @listeners kind)] (f event)))]
    (set! (.-addEventListener socket) (fn [kind f] (swap! listeners assoc kind f)))
    (set! (.-removeEventListener socket) (fn [kind _] (swap! listeners dissoc kind)))
    (set! (.-send socket) (fn [text] (swap! net update :sent conj (common-events/deserialize text))))
    (set! (.-close socket) (fn []
                             (set! (.-readyState socket) 3)
                             (js/setTimeout #(fire! "close" #js {:target socket}) 0)))
    (swap! net update :sockets conj {:socket socket
                                     :open!  #(do (set! (.-readyState socket) 1) (fire! "open" #js {}))
                                     :say!   #(fire! "message" #js {:data (common-events/serialize %)})})
    socket))


(defn- socket
  "The newest one the browser opened."
  []
  (peek (:sockets @net)))


(defn- say!
  [message]
  ((:say! (socket)) message))


(defn- until
  "A promise for when `pred` holds. Fails after a while."
  [what pred]
  (js/Promise. (fn [resolve reject]
                 (let [start (js/Date.now)
                       look  (fn look
                               []
                               (cond
                                 (pred)                          (resolve true)
                                 (< 3000 (- (js/Date.now) start)) (reject (js/Error. (str "Waited for " what)))
                                 :else                           (js/setTimeout look 5)))]
                   (look)))))


(defn- soon
  []
  (js/Promise. #(js/setTimeout % 50)))


(defn- sent
  "What the browser sent of this type."
  [event-type]
  (filter #(= event-type (:event/type %)) (:sent @net)))


(defn- edits-sent
  "The ids of the edits the browser sent, in order."
  []
  (map :event/id (filter :event/op (:sent @net))))


(defn- accept!
  [event seq]
  (say! (common-events/build-event-accepted (:event/id event) seq)))


(defn- answer!-as-the-server
  "Says what the edit `event` changed, as entry `seq` of the log, and takes it."
  [event seq uid]
  (say! (common-events/build-graph-changed-event (:event/id event) seq {:put [(records/of @db/dsdb uid)] :remove []}))
  (accept! event seq))


(defn- graph-comes!
  [db log-id seq]
  (say! (common-events/build-graph-loaded-event (records/all db) log-id seq)))


(defn- shake-hands!
  "Has the server take the newest connection, after `catch-up!` said what it has."
  [n catch-up!]
  (-> (until "a socket" #(= n (count (:sockets @net))))
      (.then (fn []
               (let [before (count (sent :presence/hello))]
                 ((:open! (socket)))
                 (catch-up!)
                 (say! (common-events/build-event-accepted (:event/id (nth (sent :presence/hello) before)))))))
      (.then #(until "the connection" (fn [] (= :connected (sync/state @rf-db/app-db)))))))


(def ^:private server {:url "http://here" :http-url "http://here" :ws-url "ws://here/ws"})


(defn- connect!
  "Connects as a new account and returns a promise for when the graph came."
  []
  (let [graph @db/dsdb]
    (swap! rf-db/app-db #(-> % (session/account-changed {:user/uid (str (random-uuid))}) (assoc :selected-db server)))
    (rf/dispatch (sync/connect server))
    (shake-hands! 1 #(graph-comes! graph "log" 1))))


(defn- with-server
  "Runs `f`, which returns a promise, with the server played here. Restores all after."
  [done f]
  (let [socket-before  js/WebSocket
        fetch-before   js/fetch
        timeout-before js/setTimeout
        toast-before   util/toast
        restore        (rf/make-restore-fn)
        finish         (fn []
                         (rf/dispatch-sync (sync/disconnect))
                         (set! js/WebSocket socket-before)
                         (set! js/fetch fetch-before)
                         (set! js/setTimeout timeout-before)
                         (set! util/toast toast-before)
                         (graph/on-missing! (constantly false))
                         (restore)
                         (done))]
    (reset! net {:sockets [] :sent [] :healthy? true :toasts []})
    ;; A page that was just loaded knows of no graph.
    (swap! rf-db/app-db dissoc :remote/position)
    ;; A browser says its color when it connects.
    (swap! rf-db/app-db assoc-in [:athens/persist :settings :color] "#0071ed")
    (set! js/WebSocket fake-socket)
    (set! (.-OPEN js/WebSocket) 1)
    (set! js/fetch (fn [_] (js/Promise.resolve #js {:ok (:healthy? @net)})))
    (set! util/toast #(swap! net update :toasts conj (.-description %)))
    (-> (f)
        (.catch (fn [error] (is (nil? (ex-message error)))))
        (.finally finish))))


(defn- reconnect-after!
  "Makes each delay before a new connection `wait` ms long. Returns an atom with the
  delays that the browser asked for."
  [wait]
  (let [timeout js/setTimeout
        asked   (atom [])]
    (set! js/setTimeout (fn [f ms]
                          (if (#{1000 2000 4000 8000 16000 30000} ms)
                            (do (swap! asked conj ms)
                                (timeout f wait))
                            (timeout f ms))))
    asked))


(defn- reconnect-at-once!
  []
  (reconnect-after! 0))


(defn- answer-within!
  "Makes the time that the browser gives the server to answer `wait` ms long."
  [wait]
  (let [timeout js/setTimeout]
    (set! js/setTimeout (fn [f ms] (timeout f (if (= 10000 ms) wait ms))))))


(defn- lost
  "A promise for when the connection is lost."
  []
  (until "a lost connection" (fn [] (= :reconnecting (sync/state @rf-db/app-db)))))


(defn- sockets
  "A promise for when the browser opened `n` of them."
  [n]
  (until (str n " sockets") (fn [] (= n (count (:sockets @net))))))


(defn- drop-from-server!
  []
  (let [s (:socket (socket))]
    (.close s)))


(defn- save!
  "An edit of this browser, made and sent as `:resolve-transact-forward` does."
  [uid text]
  (let [event (common-events/build-atomic-event (atomic-ops/make-block-save-op uid text))]
    (rf/dispatch-sync [:resolve-transact-forward event])
    event))


;; Runs first. It hears as the app registered, and the tests below register their own in
;; place of that, each with an event of its own. Nothing puts the old ones back.
(deftest whoever-hears
  (async done
         (with-server done
           (fn []
             (let [seen (atom [])]
               (rf/reg-event-fx :stage/success-db-load (fn [_ _] (swap! seen conj :graph-received) nil))
               (rf/reg-event-fx :stage/fail-db-load (fn [_ _] (swap! seen conj :load-failed) nil))
               (rf/reg-event-fx :athens.features.login.impl.events/check-again (fn [_ [_ then]] (swap! seen conj [:verify then]) nil))
               (rf/reg-event-fx :athens.features.login.impl.events/ended (fn [_ _] (swap! seen conj :login) nil))
               (rf/reg-event-fx :users/directory-fetched (fn [_ [_ users]] (swap! seen conj [:users users]) nil))
               (rf/reg-event-fx :alert/js (fn [_ [_ text]] (swap! seen conj [:alert text]) nil))
               (rf/reg-event-fx :navigate (fn [_ [_ to]] (swap! seen conj [:navigate to]) nil))
               (rf/reg-event-fx :athens.features.notifications.impl.telling/connected
                                (fn [_ _] (swap! seen conj :notify) nil))
               (-> (connect!)
                   (.then #(do (testing "boot hears of the graph, and notifications of the connection"
                                 (is (= [:graph-received :notify] @seen)))
                               (reset! seen [])
                               (say! (common-events/build-presence-session-id-event "me"))
                               (say! (common-events/build-presence-online-event {:session-id "s1" :username "Ann"}))
                               (say! (common-events/build-presence-all-online-event [{:session-id "s2" :username "Bo"}]))
                               (-> (soon)
                                   (.then (fn []
                                            (say! (common-events/build-presence-update-event "s2" {:color "red"}))
                                            (say! (common-events/build-presence-offline-event {:session-id "s1" :username "Ann"}))
                                            (say! (common-events/build-users-directory-updated-event [{:user/uid "u1" :user/display-name "Ann"}]))
                                            (soon))))))
                   (.then #(do (testing "presence and the directory hear their messages"
                                 (is (= {:session-id "me"
                                         :users      {"s2" {:session-id "s2" :username "Bo" :color "red"}}}
                                        (:presence @rf-db/app-db)))
                                 (is (= [[:users [{:user/uid "u1" :user/display-name "Ann"}]]] @seen)))
                               (reset! seen [])
                               (swap! rf-db/app-db assoc :current-route {:template "/page-t/:title" :path-params {:title "Page"}})
                               (say! (common-events/build-graph-changed-event
                                       (random-uuid) 2 {:put [] :remove [(common-db/get-page-uid @db/dsdb "Page")]}))
                               (until "the page to be left" (fn [] (some #{[:navigate :home]} @seen)))))
                   (.then #(do (testing "navigation hears of a page that is gone"
                                 (is (= [[:alert "Someone deleted the page \"Page\", or merged it into another one."]
                                         [:navigate :home]]
                                        @seen)))
                               (sync/drop-connection!)
                               (until "a lost connection" (fn [] (= :reconnecting (sync/state @rf-db/app-db))))))
                   (.then soon)
                   (.then #(do (testing "presence hears that the connection is lost"
                                 (is (nil? (:presence @rf-db/app-db))))
                               (reset! seen [])
                               (swap! rf-db/app-db assoc :presence {:session-id "me"})
                               (rf/dispatch (sync/disconnect))
                               (soon)))
                   (.then #(do (testing "and that it ended"
                                 (is (nil? (:presence @rf-db/app-db))))
                               (rf/dispatch (sync/connect server))
                               (until "a socket" (fn []
                                                   (= 1 (count (filter (fn [{:keys [socket]}] (not= 3 (.-readyState socket)))
                                                                       (:sockets @net))))))))
                   (.then #(do ((:open! (socket)))
                               (say! (common-events/build-event-rejected (:event/id (last (sent :presence/hello))) "No" {}))
                               (soon)))
                   (.then #(do (testing "the login hears that the server does not take it"
                                 (is (= [:login] @seen)))
                               (reset! seen [])
                               (swap! net assoc :healthy? false)
                               (rf/dispatch (sync/connect server))
                               (until "the check" (fn [] (= 2 (count @seen))))))
                   (.then #(testing "and that the server does not answer, and boot that nothing was loaded"
                             (is (= [[:verify [:athens.features.sync.impl.events/connection-failed]] :load-failed] @seen))))))))))


(deftest connecting
  (async done
         (with-server done
           (fn []
             (let [theirs (server-with (atomic-ops/make-page-new-op "Theirs"))
                   owner  (atom nil)
                   kept   (common-events/build-atomic-event (atomic-ops/make-block-save-op "b1" "left on the device"))]
               (swap! rf-db/app-db #(-> % (session/account-changed {:user/uid (str (random-uuid))}) (assoc :selected-db server)))
               (reset! owner (str (:user/uid (session/me @rf-db/app-db)) " " (:url server)))
               (sync/on-change! :connected (constantly []))
               (-> (kept-edits/read @owner)
                   (.then #(do (kept-edits/keep-only! @owner [kept])
                               (kept-edits/let-go!)
                               (until "the edit on the device" kept-edits/all-kept?)))
                   (.then #(do (testing "has no connection before it"
                                 (is (= :disconnected (sync/state {}))))
                               (rf/dispatch (sync/connect server))
                               (until "a socket" (fn [] (= 1 (count (:sockets @net)))))))
                   (.then #(do (testing "is connecting until the server takes the connection"
                                 (is (= :connecting (sync/state @rf-db/app-db))))
                               (shake-hands! 1 (fn [] (graph-comes! theirs "log" 1)))))
                   (.then #(do (testing "gets the graph"
                                 (is (some? (common-db/get-page-uid @db/dsdb "Theirs"))))
                               (testing "sends the edits that were left on this device"
                                 (is (= [(:event/id kept)] (edits-sent))))
                               (kept-edits/forget-all! @owner)))))))))


(deftest a-lost-connection
  (async done
         (with-server done
           (fn []
             (reconnect-at-once!)
             (let [told (atom [])]
               (rf/reg-event-fx ::told-lost (fn [_ [_ what]] (swap! told conj what) nil))
               (-> (connect!)
                   (.then #(do (sync/on-change! :lost (constantly [[::told-lost :lost]]))
                               (sync/on-change! :connected (constantly [[::told-lost :connected]]))
                               (sync/drop-connection!)
                               (until "a lost connection" (fn [] (= [:lost] @told)))))
                   (.then #(do (testing "is reconnecting"
                                 (is (= :reconnecting (sync/state @rf-db/app-db))))
                               (shake-hands! 2 (constantly nil))))
                   (.then #(do (testing "is found again by itself, and whoever hears of it is told"
                                 (is (= [:lost :connected] @told)))
                               (testing "says up to where the graph is here, to get only what came after"
                                 (is (= [nil {:log-id "log" :seq 1}]
                                        (map (comp :position :event/args) (sent :presence/hello)))))))
                   (.then #(reduce (fn [p n]
                                     (.then p (fn []
                                                (drop-from-server!)
                                                (until "one more socket" (fn [] (= n (count (:sockets @net))))))))
                                   (js/Promise.resolve)
                                   (range 3 12)))
                   (.then #(testing "is tried again however often it fails"
                             (is (= 11 (count (:sockets @net))))))))))))


(deftest a-connection-that-the-server-does-not-take
  (async done
         (with-server done
           (fn []
             (reconnect-at-once!)
             (let [told   (atom [])
                   reject (fn [data]
                            (say! (common-events/build-event-rejected (:event/id (last (sent :presence/hello))) "No" data)))]
               (rf/reg-event-fx ::told-refused (fn [_ [_ what]] (swap! told conj what) nil))
               (sync/on-change! :login-invalid (constantly [[::told-refused :login-invalid]]))
               (swap! rf-db/app-db #(-> % (session/account-changed {:user/uid (str (random-uuid))}) (assoc :selected-db server)))
               (rf/dispatch (sync/connect server))
               (-> (until "a socket" #(= 1 (count (:sockets @net))))
                   (.then #(do ((:open! (socket))) (reject {}) (soon)))
                   (.then #(do (testing "for the login, tells whoever hears that, and does not try again"
                                 (is (= [:login-invalid] @told))
                                 (is (= 1 (count (:sockets @net)))))
                               (testing "and has no connection"
                                 (is (= :disconnected (sync/state @rf-db/app-db))))
                               (rf/dispatch (sync/connect server))
                               (until "a socket" (fn [] (= 2 (count (:sockets @net)))))))
                   (.then #(do ((:open! (socket))) (reject {:protocol-error :other-version}) (soon)))
                   (.then #(testing "for its version, says to reload and does not try again"
                             (is (= :disconnected (sync/state @rf-db/app-db)))
                             (is (= [:login-invalid] @told))
                             (is (some (fn [text] (re-find #"Reload this page" text)) (:toasts @net)))
                             (is (= 2 (count (:sockets @net))))))))))))


(deftest a-server-that-does-not-answer-the-health-check
  (async done
         (with-server done
           (fn []
             (let [told  (atom [])
                   alert (atom [])]
               (rf/reg-event-fx ::told-unreachable (fn [_ [_ what]] (swap! told conj what) nil))
               (rf/reg-event-fx :alert/js (fn [_ [_ text]] (swap! alert conj text) nil))
               (swap! net assoc :healthy? false)
               (sync/on-change! :unreachable (fn [{:keys [then]}] [[::told-unreachable :unreachable] then]))
               (swap! rf-db/app-db #(-> % (session/account-changed {:user/uid (str (random-uuid))}) (assoc :selected-db server)))
               (rf/dispatch (sync/connect server))
               (-> (until "the failure" #(seq @alert))
                   (.then #(testing "tells, and says so when the event it was given is dispatched"
                             (is (= [:unreachable] @told))
                             (is (= ["Couldn't connect to remote workspace."] @alert))
                             (is (= :disconnected (sync/state @rf-db/app-db)))
                             (is (empty? (:sockets @net)))))))))))


(deftest ending-the-connection
  (async done
         (with-server done
           (fn []
             (let [told  (atom [])
                   event (atom nil)
                   owner (atom nil)]
               (rf/reg-event-fx ::told-ended (fn [_ [_ what]] (swap! told conj what) nil))
               (-> (connect!)
                   (.then #(do (reset! owner (str (:user/uid (session/me @rf-db/app-db)) " " (:url server)))
                               (sync/on-change! :disconnected (constantly [[::told-ended :disconnected]]))
                               (reset! event (save! "b1" "not answered"))
                               (until "the edit on the device" kept-edits/all-kept?)))
                   (.then #(do (rf/dispatch (sync/disconnect))
                               (until "the end" (fn [] (= [:disconnected] @told)))))
                   (.then soon)
                   (.then #(do (testing "closes it"
                                 (is (= :disconnected (sync/state @rf-db/app-db)))
                                 (is (= 3 (.-readyState (:socket (socket))))))
                               (testing "forgets where the graph was and the edits, and tells whoever hears it"
                                 (is (nil? (:remote/position @rf-db/app-db)))
                                 (is (empty? (:remote/own-edits @rf-db/app-db))))
                               (testing "still says that the server does not have every edit"
                                 (is (not (sync/saved? @rf-db/app-db))))
                               (kept-edits/kept-ids @owner)))
                   (.then #(do (testing "leaves the edits without an answer on this device"
                                 (is (= #{(str (:event/id @event))} %)))
                               (kept-edits/forget-all! @owner)))))))))


(deftest an-edit
  (async done
         (with-server done
           (fn []
             (let [event (atom nil)]
               (-> (connect!)
                   (.then #(do (reset! event (common-events/build-atomic-event (atomic-ops/make-block-save-op "b1" "typed")))
                               (let [effects (sync/make-edit @rf-db/app-db @event)]
                                 (testing "is in the graph at once"
                                   (is (= "typed" (block-string "b1"))))
                                 (testing "comes with what sends it, and nothing is sent before"
                                   (is (= [] (edits-sent)))
                                   (is (= 1 (count (:fx effects))))))
                               (d/reset-conn! db/dsdb common-db/empty-db)))
                   (.then #(do (testing "that cannot be made throws"
                                 (is (thrown? js/Error (sync/make-edit @rf-db/app-db @event))))))))))))


(deftest what-the-server-has
  (async done
         (with-server done
           (fn []
             (let [event (atom nil)]
               (-> (connect!)
                   (.then #(do (testing "is every edit, when none was made"
                                 (is (sync/saved? @rf-db/app-db))
                                 (is (sync/safe-to-leave? @rf-db/app-db false)))
                               (reset! event (save! "b1" "typed"))
                               (testing "which is safe on this device once it is there"
                                 (until "the edit on the device" kept-edits/all-kept?))))
                   (.then #(do (until "the events" (fn [] (sync/safe-to-leave? @rf-db/app-db true)))))
                   (.then #(do (is (sync/safe-to-leave? @rf-db/app-db false))
                               (testing "is not an edit without an answer"
                                 (is (not (sync/saved? @rf-db/app-db))))
                               (testing "and is sent"
                                 (is (= [(:event/id @event)] (edits-sent))))
                               (answer!-as-the-server @event 2 "b1")
                               (until "the answer" (fn [] (sync/saved? @rf-db/app-db)))))
                   (.then #(do (testing "is every edit, once it answered"
                                 (is (sync/saved? @rf-db/app-db)))
                               (rf/dispatch [::nothing])
                               (testing "may not be, while an event waits to be handled"
                                 (is (not (sync/saved? @rf-db/app-db))))
                               (testing "on the device only, nothing counts while an event waits"
                                 (is (not (sync/safe-to-leave? @rf-db/app-db true))))
                               (testing "but the answer of the server does for leaving"
                                 (is (sync/safe-to-leave? @rf-db/app-db false)))))))))))


(deftest leaving-where-nothing-can-be-kept
  (async done
         (with-server done
           (fn []
             (let [owner (atom nil)]
               (-> (connect!)
                   (.then #(do (reset! owner (str (:user/uid (session/me @rf-db/app-db)) " " (:url server)))
                               ;; Keeps nothing until `read` is called again.
                               (kept-edits/forget-all! @owner)))
                   (.then #(do (testing "is safe when the server has every edit"
                                 (is (sync/safe-to-leave? @rf-db/app-db false)))
                               (testing "but not for text that was saved just now, which the device does not have"
                                 (is (not (sync/safe-to-leave? @rf-db/app-db true))))
                               (save! "b1" "typed")
                               (testing "and not with an edit that the server has not answered"
                                 (is (not (sync/safe-to-leave? @rf-db/app-db false))))))))))))


(rf/reg-event-fx ::nothing (fn [_ _] nil))


(deftest a-refused-edit
  (async done
         (with-server done
           (fn []
             (let [event (atom nil)]
               (-> (connect!)
                   (.then #(do (reset! event (save! "b1" "refused"))
                               (say! (common-events/build-event-rejected (:event/id @event) "Not allowed" {}))
                               (until "the answer" (fn [] (= "original" (block-string "b1"))))))
                   (.then soon)
                   (.then #(testing "is taken back, and its text is offered to copy"
                             (is (= ["refused"] (:toasts @net)))))))))))


(deftest edits-and-a-lost-connection
  (async done
         (with-server done
           (fn []
             (reconnect-at-once!)
             (let [before (atom nil)
                   during (atom nil)
                   start  @db/dsdb]
               (-> (connect!)
                   (.then #(do (sync/drop-connection!)
                               (until "a lost connection" (fn [] (= :reconnecting (sync/state @rf-db/app-db))))))
                   (.then #(do (reset! before (save! "b1" "first"))
                               (until "a socket" (fn [] (= 2 (count (:sockets @net)))))))
                   (.then #(do ((:open! (socket)))
                               (reset! during (save! "b1" "second"))
                               (testing "waits until the server takes the connection"
                                 (is (= [] (edits-sent))))
                               (graph-comes! start "log" 1)
                               (say! (common-events/build-event-accepted (:event/id (last (sent :presence/hello)))))
                               (until "the edits" (fn [] (= 2 (count (edits-sent)))))))
                   (.then #(do (testing "sends what was not answered first, then what is new"
                                 (reset! during @during)
                                 (is (= (map :event/id [@before @during]) (edits-sent))))
                               (save! "b1" "third")
                               (until "one more" (fn [] (= 3 (count (edits-sent)))))))))))))


(deftest an-edit-that-was-accepted-while-the-connection-was-away
  (async done
         (with-server done
           (fn []
             (reconnect-at-once!)
             (let [start @db/dsdb
                   event (common-events/build-atomic-event (atomic-ops/make-block-new-op "b9" {:page/title "Page" :relation :last}))]
               (-> (connect!)
                   (.then #(do (rf/dispatch-sync [:resolve-transact-forward event])
                               (sync/drop-connection!)
                               (until "a lost connection" (fn [] (= :reconnecting (sync/state @rf-db/app-db))))))
                   (.then (fn []
                            (shake-hands! 2 #(graph-comes! (saved-by-server start event) "another log" 2))))
                   (.then #(do (accept! event 1)
                               (until "the answer" (fn [] (sync/saved? @rf-db/app-db)))))
                   (.then #(testing "is answered and not made twice"
                             (is (= ["b1" "b9"] (common-db/get-children-uids @db/dsdb [:node/title "Page"])))
                             (is (empty? (:remote/own-edits @rf-db/app-db)))))))))))


(deftest what-waits-for-a-part
  (async done
         (with-server done
           (fn []
             (let [server-db @db/dsdb
                   ran       (atom nil)]
               (rf/reg-event-fx ::waited (fn [_ _] (reset! ran :handled) nil))
               (swap! rf-db/app-db #(-> % (session/account-changed {:user/uid (str (random-uuid))}) (assoc :selected-db server)))
               (rf/dispatch (sync/connect server))
               (-> (shake-hands! 1 #(say! (common-events/build-graph-loaded-event (records/pages server-db) "log" 1)))
                   (.then #(do (when-here/do! [[:page "Page"]]
                                              (fn []
                                                ;; As an edit of the keyboard does.
                                                (rf/dispatch-sync [::waited])))
                               (until "a question" (fn []
                                                     (some (comp #{"Page" (common-db/get-page-uid server-db "Page")} :near :question :event/args)
                                                           (sent :graph/read))))))
                   (.then #(do (let [asked (last (sent :graph/read))]
                                 (say! (common-events/build-graph-part-event (:event/id asked) 1 (records/all server-db) nil)))
                               (until "what waited" (fn [] (= :handled @ran)))))
                   (.then #(testing "runs after the event with the answer, so it can handle one at once"
                             (is (= :handled @ran))))))))))


(deftest after-a-reconnect-that-missed-too-much
  (async done
         (with-server done
           (fn []
             (reconnect-at-once!)
             (let [start  @db/dsdb
                   missed (atom [])
                   before graph/connected!]
               (-> (connect!)
                   (.then #(do (set! graph/connected! (fn [missed?] (swap! missed conj missed?) (before missed?)))
                               (sync/drop-connection!)
                               (until "a lost connection" (fn [] (= :reconnecting (sync/state @rf-db/app-db))))))
                   (.then (fn []
                            ;; Only the pages, so the blocks that are here can be old.
                            (shake-hands! 2 #(say! (common-events/build-graph-loaded-event (records/pages start) "log" 9)))))
                   (.then #(do (testing "says that blocks may be missing"
                                 (is (= [true] @missed)))
                               (testing "and asks for those that are here"
                                 (until "a question" (fn [] (some (comp :uids :question :event/args) (sent :graph/read)))))))
                   (.finally #(set! graph/connected! before))))))))


(deftest messages-that-are-not-about-the-graph
  (async done
         (with-server done
           (fn []
             (let [heard  (atom [])
                   online  #(say! (common-events/build-presence-online-event {:session-id % :username "Ann"}))]
               (rf/reg-event-fx ::heard (fn [_ [_ & what]] (swap! heard conj (vec what)) nil))
               (testing "are heard by the function that is given, which returns nothing"
                 (is (nil? (sync/on-message! :presence/online (fn [args] [[::heard :first (:session-id args)]])))))
               (-> (connect!)
                   (.then #(do (online "1")
                               (until "a message" (fn [] (= [[:first "1"]] @heard)))))
                   (.then #(do (testing "go to whoever hears their type, and what that returns is dispatched"
                                 (is (= [[:first "1"]] @heard)))
                               (sync/on-message! :presence/online (fn [args] [[::heard :second (:session-id args)]]))
                               (online "2")
                               (until "the second" (fn [] (= 2 (count @heard))))))
                   (.then #(do (testing "one hears a type, the newest"
                                 (is (= [[:first "1"] [:second "2"]] @heard)))
                               (let [n (count (:sent @net))]
                                 (testing "go to the server when told"
                                   (is (nil? (sync/tell! (common-events/build-presence-update-event "s1" {:color "red"})))))
                                 (is (= [{:session-id "s1" :color "red"}] (map :event/args (drop n (:sent @net))))))
                               (sync/drop-connection!)
                               (until "a lost connection" (fn [] (= :reconnecting (sync/state @rf-db/app-db))))))
                   (.then #(let [n (count (:sent @net))]
                             (testing "and are lost without a connection"
                               (sync/tell! (common-events/build-presence-update-event "s1" {:color "blue"}))
                               (is (= n (count (:sent @net)))))))))))))


(deftest what-happens-to-the-graph
  (async done
         (with-server done
           (fn []
             (let [told (atom [])]
               (rf/reg-event-fx ::told-graph (fn [_ [_ what]] (swap! told conj what) nil))
               (sync/on-change! :graph-received (constantly [[::told-graph :graph-received]]))
               (-> (connect!)
                   (.then #(do (testing "is told when the pages came"
                                 (is (= [:graph-received] @told)))
                               (testing "and each thing is heard by one, the newest"
                                 (is (nil? (sync/on-change! :graph-received (constantly [[::told-graph :other]])))))
                               (graph-comes! @db/dsdb "log" 1)
                               (until "the second" (fn [] (= 2 (count @told))))))
                   (.then #(is (= [:graph-received :other] @told)))))))))


(deftest logging-out
  (async done
         (with-server done
           (fn []
             (let [asked   (atom [])
                   went    (atom 0)
                   answer  (atom false)
                   confirm js/window.confirm
                   owner   (atom nil)]
               (rf/reg-event-fx ::went (fn [_ _] (swap! went inc) nil))
               (set! js/window.confirm #(do (swap! asked conj %) @answer))
               (-> (connect!)
                   (.then #(do (reset! owner (str (:user/uid (session/me @rf-db/app-db)) " " (:url server)))
                               (rf/dispatch (sync/log-out [::went]))
                               (until "going" (fn [] (= 1 @went)))))
                   (.then #(do (testing "goes on at once when nothing would be lost"
                                 (is (= [] @asked)))
                               (save! "b1" "not answered")
                               (until "the edit on the device" kept-edits/all-kept?)))
                   (.then #(do (rf/dispatch (sync/log-out [::went]))
                               (until "the question" (fn [] (= 1 (count @asked))))))
                   (.then soon)
                   (.then #(do (testing "asks first when edits would be lost, and says how many"
                                 (is (= 1 @went))
                                 (is (re-find #"\(1\).*OK to log out and lose them" (first @asked))))
                               (reset! answer true)
                               (rf/dispatch (sync/log-out [::went]))
                               (until "going" (fn [] (= 2 @went)))))
                   (.then #(do (testing "goes on when the user says so"
                                 (is (= 2 @went)))
                               ;; Another tab left one on the device.
                               (kept-edits/keep-only! @owner [(common-events/build-atomic-event (atomic-ops/make-block-save-op "b1" "of another tab"))])
                               (kept-edits/let-go!)
                               (until "the edit on the device" kept-edits/all-kept?)))
                   (.then #(do (rf/dispatch (sync/log-out [::went]))
                               (until "the question" (fn [] (= 3 (count @asked))))))
                   (.then #(testing "counts those that other tabs left on this device"
                             (is (re-find #"\(2\)" (last @asked)))))
                   (.then #(kept-edits/forget-all! @owner))
                   (.finally #(set! js/window.confirm confirm))))))))


(deftest text-for-a-block-that-is-not-here
  (async done
         (with-server done
           (fn []
             (reconnect-at-once!)
             (let [seq   (atom 1)
                   gone! (fn [uid]
                           ;; Someone else deletes the block that is being typed in.
                           (let [event (common-events/build-atomic-event (atomic-ops/make-block-remove-op uid))]
                             (swap! rf-db/app-db assoc :editing/uid uid)
                             (say! (common-events/build-graph-changed-event (:event/id event) (swap! seq inc) {:put [] :remove [uid]}))
                             (until "the block to go" #(nil? (block-string uid)))))
                   late! (fn [uid text]
                           (swap! net assoc :toasts [])
                           (rf/dispatch (sync/late-save uid text))
                           (soon))]
               (-> (connect!)
                   (.then #(gone! "b1"))
                   (.then #(late! "b8" "from nowhere"))
                   (.then #(do (testing "not for a block that was not being edited"
                                 (is (= [] (:toasts @net))))
                               (late! "b1" "original and more")))
                   (.then #(do (testing "is offered to copy when someone deleted the block that was being edited"
                                 (is (= ["original and more"] (:toasts @net))))
                               (late! "b1" "original and more")))
                   (.then #(do (testing "once"
                                 (is (= [] (:toasts @net))))
                               (soon)))
                   (.then #(is (= [] (:toasts @net))))))))))


(deftest a-login-that-ends-while-the-connection-is-lost
  (async done
         (with-server done
           (fn []
             (reconnect-at-once!)
             (let [outage (atom nil)]
               (-> (connect!)
                   (.then #(do (sync/drop-connection!)
                               (sockets 2)))
                   (.then #(do (reset! outage (:remote/outage @rf-db/app-db))
                               (is (some? @outage))
                               ((:open! (socket)))
                               (say! (common-events/build-event-rejected (:event/id (last (sent :presence/hello))) "No" {}))
                               (soon)))
                   (.then #(do (testing "leaves no connection"
                                 (is (= :disconnected (sync/state @rf-db/app-db))))
                               ;; As 5 seconds after the connection was lost.
                               (rf/dispatch-sync [:athens.features.sync.impl.events/still-offline @outage])
                               (testing "and the login page does not say that changes wait for a connection"
                                 (is (= [] (:toasts @net))))))))))))


(defn- slow-health-check!
  "Makes the health check wait. Returns an atom with a function per check, which lets
  it answer with whether the server is well."
  []
  (let [answers (atom [])]
    (set! js/fetch (fn [_]
                     (js/Promise. (fn [resolve] (swap! answers conj #(resolve #js {:ok %}))))))
    answers))


(deftest ending-the-connection-during-the-health-check
  (async done
         (with-server done
           (fn []
             (let [answers (slow-health-check!)
                   told    (atom [])
                   connect (fn [n]
                             (rf/dispatch (sync/connect server))
                             (until "the health check" #(= n (count @answers))))]
               (rf/reg-event-fx ::told-slow (fn [_ [_ what]] (swap! told conj what) nil))
               (sync/on-change! :unreachable (constantly [[::told-slow :unreachable]]))
               (swap! rf-db/app-db #(-> % (session/account-changed {:user/uid (str (random-uuid))}) (assoc :selected-db server)))
               (-> (connect 1)
                   (.then #(do (testing "is connecting while the check waits"
                                 (is (= :connecting (sync/state @rf-db/app-db))))
                               (rf/dispatch (sync/disconnect))
                               (soon)))
                   (.then #(do (testing "has no connection"
                                 (is (= :disconnected (sync/state @rf-db/app-db))))
                               ((first @answers) true)
                               (soon)))
                   (.then #(do (testing "opens none when the server answers"
                                 (is (= [] (:sockets @net)))
                                 (is (= :disconnected (sync/state @rf-db/app-db))))
                               (connect 2)))
                   (.then #(do (rf/dispatch (sync/disconnect))
                               (soon)))
                   (.then #(do ((second @answers) false)
                               (soon)))
                   (.then #(do (testing "tells nobody when the check fails"
                                 (is (= [] @told)))
                               (connect 3)))
                   (.then #(connect 4))
                   (.then #(do (run! (fn [answer] (answer true)) (drop 2 @answers))
                               (soon)))
                   (.then #(testing "and a new connect takes the place of one that still checks"
                             (is (= 1 (count (:sockets @net))))))))))))


(deftest ending-the-connection-while-the-device-is-read
  (async done
         (with-server done
           (fn []
             (swap! rf-db/app-db #(-> % (session/account-changed {:user/uid (str (random-uuid))}) (assoc :selected-db server)))
             (rf/dispatch-sync (sync/connect server))
             (rf/dispatch-sync (sync/disconnect))
             (-> (soon)
                 (.then #(do (testing "opens none after it"
                               (is (= :disconnected (sync/state @rf-db/app-db)))
                               (is (= [] (:sockets @net))))
                             (set! js/fetch (fn [_]
                                              (swap! net update :checks (fnil inc 0))
                                              (js/Promise.resolve #js {:ok true})))
                             (rf/dispatch-sync (sync/connect server))
                             (rf/dispatch-sync (sync/connect server))
                             (sockets 1)))
                 (.then soon)
                 (.then #(testing "and a new connect takes the place of one that still reads"
                           (is (= 1 (:checks @net) (count (:sockets @net)))))))))))


(deftest logged-out
  (async done
         (with-server done
           (fn []
             (let [owner (atom nil)
                   event (atom nil)]
               (-> (connect!)
                   (.then #(do (reset! owner (str (:user/uid (session/me @rf-db/app-db)) " " (:url server)))
                               (reset! event (save! "b1" "not answered"))
                               (until "the edit on the device" kept-edits/all-kept?)))
                   (.then #(do (rf/dispatch (sync/logged-out nil))
                               (soon)))
                   (.then #(do (testing "for nobody, ends the connection"
                                 (is (= :disconnected (sync/state @rf-db/app-db))))
                               (kept-edits/kept-ids @owner)))
                   (.then #(do (testing "and leaves the edits on this device"
                                 (is (= #{(str (:event/id @event))} %)))
                               (rf/dispatch (sync/connect server))
                               (sockets 2)))
                   (.then #(do ((:open! (socket)))
                               (is (not (sync/saved? @rf-db/app-db)))
                               (rf/dispatch (sync/logged-out (:user/uid (session/me @rf-db/app-db))))
                               (soon)))
                   (.then #(do (testing "for a user, ends the connection"
                                 (is (= :disconnected (sync/state @rf-db/app-db)))
                                 (is (= 3 (.-readyState (:socket (socket))))))
                               (kept-edits/kept-ids @owner)))
                   (.then #(do (testing "and takes their edits off this device"
                                 (is (= #{} %)))
                               (testing "which leaving does not wait for"
                                 (is (sync/safe-to-leave? @rf-db/app-db false)))))))))))


(deftest an-edit-that-can-never-be-sent
  (async done
         (with-server done
           (fn []
             (reconnect-at-once!)
             ;; More than the server takes in one message.
             (let [huge (apply str (repeat 1100000 "x"))
                   back (fn [] (until "the answer" #(= "original" (block-string "b1"))))]
               (-> (connect!)
                   (.then #(do (save! "b1" huge)
                               (back)))
                   (.then soon)
                   (.then #(do (testing "is refused, and its text offered to copy"
                                 (is (= [(count huge)] (map count (:toasts @net))))
                                 (is (= [] (edits-sent))))
                               (swap! net assoc :toasts [])
                               (sync/drop-connection!)
                               (lost)))
                   (.then #(do (save! "b1" huge)
                               (shake-hands! 2 (constantly nil))))
                   (.then back)
                   (.then soon)
                   (.then #(testing "also when it was made without a connection"
                             (is (= [(count huge)] (map count (:toasts @net))))
                             (is (= [] (edits-sent)))))))))))


(deftest ending-the-connection-while-it-waits-to-try-again
  (async done
         (with-server done
           (fn []
             (reconnect-after! 100)
             (-> (connect!)
                 (.then #(do (sync/drop-connection!)
                             (lost)))
                 (.then #(do (rf/dispatch (sync/disconnect))
                             (js/Promise. (fn [resolve] (js/setTimeout resolve 300)))))
                 (.then #(testing "opens no connection after it"
                           (is (= 1 (count (:sockets @net))))
                           (is (= :disconnected (sync/state @rf-db/app-db))))))))))


(deftest what-waits-when-the-connection-is-lost
  (async done
         (with-server done
           (fn []
             (let [server-db @db/dsdb
                   said      (atom [])]
               (swap! rf-db/app-db #(-> % (session/account-changed {:user/uid (str (random-uuid))}) (assoc :selected-db server)))
               (rf/dispatch (sync/connect server))
               (-> (shake-hands! 1 #(say! (common-events/build-graph-loaded-event (records/pages server-db) "log" 1)))
                   (.then #(do (graph/when-here! [[:page "Page"]] (fn [] (swap! said conj :here)) (fn [] (swap! said conj :not-here)))
                               (is (= [] @said))
                               (sync/drop-connection!)
                               (lost)))
                   (.then soon)
                   (.then #(testing "gives up, as no answer comes"
                             (is (= [:not-here] @said))))))))))


(deftest the-delay-before-a-new-try
  (async done
         (with-server done
           (fn []
             (let [asked (reconnect-at-once!)]
               (-> (connect!)
                   (.then #(do (sync/drop-connection!)
                               (sockets 2)))
                   (.then #(do (drop-from-server!)
                               (sockets 3)))
                   (.then #(shake-hands! 3 (constantly nil)))
                   (.then soon)
                   (.then #(do (sync/drop-connection!)
                               (sockets 4)))
                   (.then #(testing "gets longer, and starts over after a connection that worked"
                             (is (= [1000 2000 1000] @asked))))))))))


(deftest a-server-that-does-not-answer
  (async done
         (with-server done
           (fn []
             (reconnect-at-once!)
             (let [tell! #(sync/tell! (common-events/build-presence-update-event "s1" {:color "red"}))
                   ;; What came clears the wait for an answer.
                   answer! #(say! (common-events/build-presence-session-id-event "me"))]
               (-> (connect!)
                   (.then #(do (answer!)
                               (answer-within! 20)
                               (tell!)
                               (answer!)
                               (soon)))
                   (.then #(do (testing "keeps the connection when something comes"
                                 (is (= 1 (count (:sockets @net)))))
                               (tell!)
                               (sockets 2)))
                   (.then #(testing "gets a new connection when nothing comes in time"
                             (is (= :reconnecting (sync/state @rf-db/app-db)))))))))))


(deftest when-the-network-or-the-user-comes-back
  (async done
         (with-server done
           (fn []
             (reconnect-after! 100000)
             (-> (connect!)
                 (.then #(do (sync/drop-connection!)
                             (lost)))
                 (.then #(do (.dispatchEvent js/window (js/Event. "online"))
                             (testing "tries again at once when the browser is online"
                               (is (= 2 (count (:sockets @net)))))
                             (drop-from-server!)
                             (soon)))
                 (.then #(do (is (= 2 (count (:sockets @net))))
                             (.dispatchEvent js/document (js/Event. "visibilitychange"))
                             (testing "and when the page is shown"
                               (is (= 3 (count (:sockets @net))))))))))))
