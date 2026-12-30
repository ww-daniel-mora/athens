(ns athens.features.login.view-test
  "What the login page draws and sends."
  (:require
    ["/theme/theme" :refer [theme]]
    ["@chakra-ui/react" :refer [ChakraProvider]]
    [athens.card-stage            :as stage]
    [athens.features.login.core   :as login]
    [athens.features.login.view   :as view]
    [athens.features.people.core  :as people]
    [cljs.test                    :refer-macros [async deftest is testing]]
    [re-frame.core                :as rf]
    [re-frame.db                  :as rf-db]
    [reagent.dom.client           :as rdom]))


(def ^:private asked (atom []))
(def ^:private heard (atom []))


(defn- tick
  []
  (js/Promise. (fn [ok] (js/setTimeout ok 60))))


(defn- type!
  [el label text]
  (let [label (some #(when (= label (.-textContent %)) %) (array-seq (.querySelectorAll el "label")))
        input (some-> label (.-htmlFor) (js/document.getElementById))]
    (is (some? input) (str "the field of " (some-> label .-textContent)))
    (when input
      (let [set-value (.-set (js/Object.getOwnPropertyDescriptor (.-prototype js/HTMLInputElement) "value"))]
        (.call set-value input text)
        (.dispatchEvent input (js/Event. "input" #js {:bubbles true}))))))


(defn- press!
  [el]
  (some-> (.querySelector el "button[type=submit]") .click))


(defn- labels
  [el]
  (mapv #(.-textContent %) (array-seq (.querySelectorAll el "label"))))


(defn- text
  [el]
  (.-textContent el))


(defn- sso-link
  [el]
  (some-> (.querySelector el "a") (.getAttribute "href")))


(defn- draw
  "Draws the page at the address with `hash`, after the server answered `refusal` at the
  start, and calls `f` with its element. `f` returns a promise."
  [hash refusal f]
  (let [el     (js/document.createElement "div")
        _      (js/document.body.appendChild el)
        root   (rdom/create-root el)
        before (.. js/window -location -href)]
    (.replaceState js/history nil "" hash)
    (reset! rf-db/app-db {})
    (reset! asked [])
    (reset! heard [])
    (rf/clear-subscription-cache!)
    ;; The server says who is signed in, and login takes it in.
    (rf/dispatch-sync (login/check {}))
    (rf/dispatch-sync (conj (:on-failure (peek @asked)) {:status 401 :body refusal}))
    (rdom/render root [:> ChakraProvider {:value theme} [view/page]])
    (-> (tick)
        (.then #(f el))
        (.finally (fn []
                    (rdom/unmount root)
                    (.remove el)
                    (.replaceState js/history nil "" before))))))


(defn- submit
  "Fills the fields, sends the form, and gives the request on."
  [el fields]
  (doseq [[label value] fields]
    (type! el label value))
  (-> (tick)
      (.then #(do (press! el) (tick)))
      (.then #(peek @asked))))


(defn- sent
  [request]
  ((juxt :method :path :body) request))


(deftest the-login-page
  (async done
         (let [restore (rf/make-restore-fn)
               app     @rf-db/app-db]
           (rf/reg-fx :api #(swap! asked conj %))
           (rf/reg-event-fx :loading/unset (fn [_ _] nil))
           (rf/reg-event-fx :boot (fn [_ _] (swap! heard conj :boot) nil))
           (-> (draw "#/login" {}
                     (fn [el]
                       (testing "is the login, without single sign-on where there is none"
                         (is (= ["Email" "Password"] (labels el)))
                         (is (re-find #"Log in to Athens" (text el)))
                         (is (nil? (sso-link el))))
                       (-> (submit el [["Email" "ada@athens.test"] ["Password" "secret one"]])
                           (.then (fn [request]
                                    (testing "logs in, and then boots"
                                      (is (= [:post "/auth/login" {:email "ada@athens.test" :password "secret one"}]
                                             (sent request))))
                                    (rf/dispatch-sync (conj (:on-failure request) {:status 401 :body {:detail "Wrong password."}}))
                                    (tick)))
                           (.then (fn []
                                    (testing "says why the server refused"
                                      (is (re-find #"Wrong password\." (text el))))
                                    (rf/dispatch-sync (conj (:on-failure (peek @asked)) {:status 500}))
                                    (tick)))
                           (.then (fn []
                                    (testing "says so when the server gives no reason"
                                      (is (re-find #"Something went wrong\." (text el))))
                                    (press! el)
                                    (tick)))
                           (.then (fn []
                                    (testing "takes the message away at the next try"
                                      (is (not (re-find #"Something went wrong" (text el)))))
                                    (rf/dispatch-sync (conj (:on-success (peek @asked)) nil))
                                    (tick)))
                           (.then #(testing "boots when the server lets them in"
                                     (is (= [:boot] @heard)))))))
               (.then #(draw "/" {:oidc-enabled true}
                             (fn [el]
                               (testing "is the login at any other address, with single sign-on where there is one"
                                 (is (= ["Email" "Password"] (labels el)))
                                 (is (= "/oidc/login" (sso-link el)))
                                 (is (re-find #"Continue with OIDC" (text el))))
                               (tick))))
               (.then #(draw "#/login" {:bootstrap-available true}
                             (fn [el]
                               (testing "is the first account while there is none"
                                 (is (= ["Name" "Email" "Password" "Setup token"] (labels el))))
                               (-> (submit el [["Name" "Ada"] ["Email" "ada@athens.test"]
                                               ["Password" "secret two"] ["Setup token" "tok-9"]])
                                   (.then (fn [request]
                                            (testing "makes the first account"
                                              (is (= [:post "/auth/bootstrap"
                                                      {:email "ada@athens.test" :password "secret two"
                                                       :display-name "Ada" :bootstrap-token "tok-9"}]
                                                     (sent request))))))))))
               (.then #(draw "#/invite/in v+1" {:oidc-enabled true}
                             (fn [el]
                               (testing "is the invite at the address of one"
                                 (is (re-find #"Accept your invite" (text el)))
                                 (is (= ["Name" "Email" "Password"] (labels el)))
                                 (is (= (str "/oidc/invite?invite-token=" (js/encodeURIComponent (subs (.. js/window -location -hash) 9)))
                                        (sso-link el))))
                               (-> (submit el [["Name" "Bo"] ["Email" "bo@athens.test"] ["Password" "secret three"]])
                                   (.then (fn [request]
                                            (testing "accepts the invite"
                                              (is (= [:post "/auth/complete-invite"
                                                      {:invite-token (subs (.. js/window -location -hash) 9)
                                                       :email        "bo@athens.test"
                                                       :password     "secret three"
                                                       :display-name "Bo"}]
                                                     (sent request))))))))))
               (.catch #(is (nil? %) (str %)))
               (.finally (fn []
                           (restore)
                           (reset! rf-db/app-db app)
                           (rf/clear-subscription-cache!)
                           (done)))))))


(defn- field
  [el selector]
  (first (stage/all el selector)))


(defn- leave-name!
  "Goes into the field of your name, and out of it."
  [el]
  (let [input (field el "input[aria-label='Display name']")]
    (doseq [event ["focusin" "focusout"]]
      (.dispatchEvent input (js/FocusEvent. event #js {:bubbles true}))))
  (stage/tick))


(deftest your-card
  (async done
         (stage/stage
           (stage/signed-in stage/ada {:oidc-enabled true})
           [(first (people/load)) (first (login/log-out))]
           done
           (fn []
             (let [left (atom 0)]
               (rf/reg-fx :athens.features.login.impl.events/leave-for-provider! (fn [_] (swap! left inc)))
               (stage/drawn
                 [view/profile]
                 (fn [el]
                   (testing "shows your name, address, role and how you signed in"
                     (is (= "Ada" (.-value (field el "input[aria-label='Display name']"))))
                     (is (re-find #"Emailada@athens\.testRoleadminSigned in withPassword" (stage/text el))))
                   (testing "asks for nothing when it appears"
                     (is (= [] (stage/request))))
                   (-> (stage/set!* (field el "input[aria-label='Display name']") "Ada L")
                       (.then #(leave-name! el))
                       (.then (fn []
                                (testing "saves the name"
                                  (is (= [[:patch "/users/u-ada9" {:display-name "Ada L"}]] (stage/request))))
                                (testing "reads the account that the server sends back"
                                  (is (= {:user/role :member} ((:read (first @stage/asked)) {:role "member"}))))
                                (stage/refuse! "/users/u-ada9" "That name is taken.")))
                       (.then (fn []
                                (testing "says why the server refused"
                                  (is (stage/own? "That name is taken." "login"))
                                  (is (re-find #"That name is taken\." (stage/text el))))
                                (leave-name! el)))
                       (.then (fn []
                                (testing "takes the message away at the next try"
                                  (is (not (re-find #"is taken" (stage/text el)))))
                                (stage/answer! "/users/u-ada9" (assoc stage/ada :user/display-name "Ada L"))))
                       (.then (fn []
                                (testing "shows the saved name, and asks for the people again"
                                  (is (= "Ada L" (.-value (field el "input[aria-label='Display name']"))))
                                  (is (= [(people/load)] @stage/heard)))
                                (reset! stage/asked [])
                                (stage/click! el "Connect single sign-on")))
                       (.then #(stage/set!* (field el "input[type=password]") "secret one"))
                       (.then #(stage/click! el "Continue"))
                       (.then (fn []
                                (testing "connects single sign-on with your password"
                                  (is (= [[:post "/auth/connect" {:password "secret one"}]] (stage/request))))
                                (stage/refuse! "/auth/connect" "Wrong password.")))
                       (.then (fn []
                                (testing "says why the server did not connect"
                                  (is (= ["Wrong password."] (mapv stage/text (stage/all el "[role=alert]")))))
                                (stage/click! el "Continue")))
                       (.then #(stage/answer! "/auth/connect" nil))
                       (.then (fn []
                                (testing "goes to the single sign-on service when the server allows it"
                                  (is (= 1 @left)))
                                (stage/click! el "Cancel")))
                       (.then (fn []
                                (testing "closes the form again"
                                  (is (nil? (field el "input[type=password]"))))
                                (reset! stage/heard [])
                                (stage/click! el "Log out")))
                       (.then #(testing "logs out"
                                 (is (= [(login/log-out)] @stage/heard))))))))))))


(deftest your-card-with-single-sign-on
  (async done
         (stage/stage
           (stage/signed-in (assoc stage/ada :user/auth-method :oidc :user/role :member) {:oidc-enabled true})
           [] done
           (fn []
             (stage/drawn
               [view/profile]
               (fn [el]
                 (testing "shows your name, which only the provider can change"
                   (is (re-find #"AdaYour name and email come from single sign-on" (stage/text el)))
                   (is (nil? (field el "input[aria-label='Display name']"))))
                 (testing "says so, and offers to connect nothing"
                   (is (re-find #"RolememberSigned in withSingle sign-on" (stage/text el)))
                   (is (= [] (stage/named el "button" "Connect single sign-on"))))
                 (stage/tick)))))))


(deftest your-card-where-there-is-no-single-sign-on
  (async done
         (stage/stage
           (stage/signed-in) [] done
           (fn []
             (stage/drawn
               [view/profile]
               (fn [el]
                 (testing "offers none"
                   (is (= [] (stage/named el "button" "Connect single sign-on"))))
                 (stage/tick)))))))


(deftest the-card-and-the-login-page
  (async done
         (stage/stage
           (stage/signed-in) [] done
           (fn []
             (stage/drawn
               [:div [:div#card [view/profile]] [:div#page [view/page]]]
               (fn [el]
                 (let [card (field el "#card")
                       page (field el "#page")]
                   (-> (stage/set!* (field card "input[aria-label='Display name']") "Ada L")
                       (.then #(leave-name! card))
                       (.then #(stage/refuse! "/users/u-ada9" "no-name"))
                       (.then (fn []
                                (testing "do not show the failure of the card on the page"
                                  (is (re-find #"no-name" (stage/text card)))
                                  (is (not (re-find #"no-name" (stage/text page)))))
                                (some-> (.querySelector page "button[type=submit]") .click)
                                (stage/tick)))
                       (.then #(stage/refuse! "/auth/login" "no-login"))
                       (.then #(testing "nor that of the page on the card"
                                 (is (re-find #"no-login" (stage/text page)))
                                 (is (not (re-find #"no-login" (stage/text card))))))))))))))
