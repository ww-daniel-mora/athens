(ns athens.features.login.core-test
  "What logging in and out promises. Uses only the public functions, plays the server,
  and hears what login asks of the rest of the app."
  (:require
    [athens.features.graphs.core        :as graphs]
    [athens.features.login.core         :as login]
    [athens.features.notifications.core :as notifications]
    [athens.features.people.core        :as people]
    [athens.features.session.core       :as session]
    [athens.features.sync.core          :as sync]
    [cljs.test                          :refer-macros [deftest is testing]]
    [day8.re-frame.test                 :refer [run-test-sync]]
    [re-frame.core                      :as rf]
    [re-frame.db                        :as rf-db]))


(def ^:private world (atom nil))


(def ^:private server {:url "http://here" :ws-url "ws://here"})


(def ^:private ada {:user/uid "u-ada9" :user/display-name "Ada"})


(def ^:private answer
  {:user ada :instance-features {:queries true} :smtp-enabled true})


(def ^:private opening
  [(sync/connect server) (graphs/load) (people/load)])


(defn- heard!
  [what]
  (swap! world update :heard conj what))


(defn- outside!
  "Stands for the server and for the parts of the app that login asks."
  []
  (reset! world {:asked [] :heard [] :toasts []})
  (rf/reg-fx :api #(swap! world update :asked conj %))
  (rf/reg-fx :toast #(swap! world update :toasts conj (js->clj % :keywordize-keys true)))
  (doseq [event [(first (sync/connect server))
                 (first (graphs/load))
                 (first (people/load))
                 (first (sync/log-out [:next]))
                 (first (sync/logged-out "u"))
                 (first (notifications/forget-remembered "u"))
                 :loading/unset
                 :boot
                 ::went-on]]
    (rf/reg-event-fx event (fn [_ [_ :as v]] (heard! v) nil)))
  (reset! rf-db/app-db {:something "else"}))


(defn- asked
  []
  (peek (:asked @world)))


(defn- heard
  []
  (:heard @world))


(defn- answer!
  "Lets the server answer the last request with success."
  [body]
  (rf/dispatch (conj (:on-success (asked)) body)))


(defn- refuse!
  [body]
  (rf/dispatch (conj (:on-failure (asked)) {:status 401 :body body})))


(defn- at
  "Calls `f` at this address."
  [address f]
  (let [before (.. js/window -location -href)]
    (.replaceState js/history nil "" address)
    (try (f)
         (finally (.replaceState js/history nil "" before)))))


(defn- query
  []
  (.. js/window -location -search))


(deftest check
  (testing "asks the server who is signed in"
    (run-test-sync
      (outside!)
      (rf/dispatch (login/check server))
      (is (= "/auth/session" (:path (asked))))
      (is (= :checking (session/status)))
      (is (= [] (heard)))))

  (testing "reads what the server sends"
    (run-test-sync
      (outside!)
      (rf/dispatch (login/check server))
      (is (= {:user {:user/uid "u1" :user/role :admin} :oidc-enabled true}
             ((:read (asked)) {:user {:uid "u1" :role "admin"} :oidcEnabled true})))))

  (testing "opens Athens when someone is: connects, loads the graphs and the people, in this order"
    (run-test-sync
      (outside!)
      (rf/dispatch (login/check server))
      (answer! answer)
      (is (= opening (heard)))
      (is (= :signed-in (session/status)))
      (is (= ada (session/me)))
      (is (= {:queries true} (session/parts)))
      (is (true? (session/can? :email)))
      (is (= "else" (:something @rf-db/app-db)))
      (is (= [] (:toasts @world)))))

  (testing "shows the login page when nobody is, and takes the spinner away"
    (run-test-sync
      (outside!)
      (rf/dispatch (login/check server))
      (refuse! {:oidc-enabled true})
      (is (= :signed-out (session/status)))
      (is (true? (session/can? :single-sign-on)))
      (is (= [[:loading/unset]] (heard)))
      (is (= "else" (:something @rf-db/app-db)))))

  (testing "shows the login page when the server does not answer"
    (run-test-sync
      (outside!)
      (rf/dispatch (login/check server))
      (refuse! nil)
      (is (= :signed-out (session/status)))
      (is (= [[:loading/unset]] (heard))))))


(def ^:private words
  {"connected"       ["success" "Your account is connected" "From now on, log in with single sign-on. Your password no longer works."]
   "identity-taken"  ["error" "Single sign-on" "Not connected: another account here already uses that sign-in."]
   "connect-expired" ["error" "Single sign-on" "Not connected: it took too long. Try again in Settings."]
   "cancelled"       ["error" "Single sign-on" "Single sign-on was cancelled."]
   "unavailable"     ["error" "Single sign-on" "The single sign-on service does not answer. Try again later."]
   "missing-invite"  ["error" "Single sign-on" "This invite link is not complete. Ask for a new one."]
   "unverified-address" ["error" "Single sign-on" "The single sign-on service has not confirmed your email address, so you did not get an account. Confirm it there, then try again."]
   "address-taken"   ["error" "Single sign-on" "An account here already has your email address. If it is yours and has a password, log in with it and connect single sign-on in Settings. If not, ask an admin."]
   "not-set-up"      ["error" "Single sign-on" "This Athens has no admin yet. Create that account first."]
   "not-invited"     ["error" "Single sign-on" "No account here uses that sign-in. If you have a password, log in with it and connect single sign-on in Settings. If not, ask an admin for an invite."]})


(deftest what-single-sign-on-answered
  (testing "is said in a message to who is signed in, once"
    (doseq [[outcome [status title text]] words]
      (at (str "?oidc=" outcome "&keep=1")
          #(run-test-sync
             (outside!)
             (rf/dispatch (login/check server))
             (answer! answer)
             (is (= [{:status status :title title :description text :duration 10000}] (:toasts @world)))
             (is (= "?keep=1" (query)))))))

  (testing "is left for the login page for who is not, once"
    (at "?oidc=cancelled"
        #(run-test-sync
           (outside!)
           (rf/dispatch (login/check server))
           (refuse! {})
           (is (= [] (:toasts @world)))
           (is (= "" (query))))))

  (testing "is nothing for an answer that the browser does not know"
    (at "?oidc=surprise"
        #(run-test-sync
           (outside!)
           (rf/dispatch (login/check server))
           (answer! answer)
           (is (= [] (:toasts @world)))
           (is (= "?oidc=surprise" (query)))))))


(deftest check-again
  (testing "asks the server who is signed in"
    (run-test-sync
      (outside!)
      (rf/dispatch (login/check-again [::went-on 7]))
      (is (= "/auth/session" (:path (asked))))
      (is (= [] (heard)))))

  (testing "goes on with what the caller wanted when someone still is"
    (run-test-sync
      (outside!)
      (swap! rf-db/app-db session/signed-in answer)
      (rf/dispatch (login/check-again [::went-on 7]))
      (answer! {:user {}})
      (is (= [[::went-on 7]] (heard)))
      (is (= :signed-in (session/status)))))

  (testing "does nothing when someone still is and the caller wanted nothing"
    (run-test-sync
      (outside!)
      (swap! rf-db/app-db session/signed-in answer)
      (rf/dispatch (login/check-again nil))
      (answer! {:user {}})
      (is (= [] (heard)))
      (is (= :signed-in (session/status)))))

  (testing "shows the login page when nobody is, and keeps the account for the edits"
    (run-test-sync
      (outside!)
      (swap! rf-db/app-db session/signed-in answer)
      (rf/dispatch (login/check-again [::went-on 7]))
      (refuse! nil)
      (is (= :signed-out (session/status)))
      (is (= ada (session/me)))
      (is (= [[:loading/unset]] (heard))))))


(deftest log-out
  (testing "leaves it to sync to ask first, and asks the server only then"
    (run-test-sync
      (outside!)
      (swap! rf-db/app-db session/signed-in answer)
      (rf/dispatch (login/log-out))
      (is (= [(first (sync/log-out [:next]))] (map first (heard))))
      (is (= [] (:asked @world)))
      (is (= :signed-in (session/status)))
      (rf/dispatch (second (first (heard))))
      (is (= [:post "/auth/logout"] ((juxt :method :path) (asked))))
      (is (= :signed-in (session/status)))))

  (testing "then ends the connection and forgets who was to be notified"
    (run-test-sync
      (outside!)
      (swap! rf-db/app-db session/signed-in answer)
      (rf/dispatch (login/log-out))
      (rf/dispatch (second (first (heard))))
      (swap! world assoc :heard [])
      (answer! nil)
      (is (= :signed-out (session/status)))
      (is (nil? (session/me)))
      (is (= "else" (:something @rf-db/app-db)))
      (is (= [(sync/logged-out "u-ada9") (notifications/forget-remembered "u-ada9")] (heard)))))

  (testing "does the same when the server does not answer"
    (run-test-sync
      (outside!)
      (swap! rf-db/app-db session/signed-in answer)
      (rf/dispatch (login/log-out))
      (rf/dispatch (second (first (heard))))
      (swap! world assoc :heard [])
      (refuse! nil)
      (is (= :signed-out (session/status)))
      (is (nil? (session/me)))
      (is (= [(sync/logged-out "u-ada9") (notifications/forget-remembered "u-ada9")] (heard))))))
