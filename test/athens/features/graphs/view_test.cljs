(ns athens.features.graphs.view-test
  "What the cards in Settings do with a graph's people and agents."
  (:require
    [athens.card-stage            :refer [ada all answer! asked click! drawn named refuse! request set!* signed-in
                                          stage text tick]]
    [athens.features.graphs.core  :as graphs]
    [athens.features.graphs.view  :as graphs.view]
    [athens.features.session.core :as session]
    [athens.lib.wire.core         :as wire]
    [cljs.test                    :refer-macros [async deftest is]]
    [clojure.string               :as str]
    [re-frame.core                :as rf]
    [re-frame.db                  :as rf-db]))


(def ^:private book
  {:uid "k7m2" :name "Book Club" :color "red" :role "owner" :address "/g/k7m2/" :agentAccess "none"
   :people [{:uid "u-ada9" :displayName "Ada" :role "owner"} {:uid "bo" :displayName "Bo" :role "member"}]})


(defn- tell!
  "Lets the server answer the newest request for `path` with this JSON."
  [path json]
  (let [{:keys [read all?] :or {read wire/internal}} (last (filter #(= path (:path %)) @asked))]
    (answer! path (if all? (mapv read json) (read json)))))


(defn- with-graph
  "Draws `component` with the graph open, and calls `f` with the page."
  [component db done f]
  (let [address (.. js/window -location -pathname)]
    (.replaceState js/history nil "" "/g/k7m2/")
    (stage db []
           (fn []
             (.replaceState js/history nil "" address)
             (done))
           (fn []
             (rf/dispatch (graphs/load))
             (-> (tick)
                 (.then #(tell! "/graphs" [book]))
                 (.then #(drawn component f)))))))


(defn- type-address!
  [body address]
  (-> (click! body " Add a person")
      (.then #(set!* (first (all body "input[type=email]")) address))
      (.then #(click! body "Add"))))


(deftest adding-a-person
  (async done
         (with-graph [graphs.view/people] (signed-in) done
           (fn [body]
             (-> (type-address! body "cy@athens.test")
                 (.then (fn []
                          (is (= [:post "/graphs/k7m2/people" {:email "cy@athens.test"}] (last (request))))
                          (tell! "/graphs/k7m2/people"
                                 (update book :people conj {:uid "cy" :displayName "Cy" :role "member"}))))
                 (.then (fn []
                          (is (str/includes? (text body) "Cy"))
                          (is (empty? (all body "input[type=email]")) "the field is gone"))))))))


(defn- no-account!
  []
  (rf/dispatch (conj (:on-failure (last @asked))
                     {:status 409 :body {:type "urn:athens:problem:no-account" :detail "No account has this address."}}))
  (tick))


(deftest an-admin-invites-someone-without-an-account
  (async done
         (with-graph [graphs.view/people] (signed-in) done
           (fn [body]
             (-> (type-address! body "cy@athens.test")
                 (.then no-account!)
                 (.then #(click! body "Make an invite link"))
                 (.then (fn []
                          (is (= [:post "/admin/invites" {:kind "link" :role "member" :graph "k7m2"}] (last (request))))
                          (tell! "/admin/invites" {:url "/invite#abc"})))
                 (.then #(is (str/includes? (text body) (str (.. js/window -location -origin) "/invite#abc")))))))))


(deftest others-are-told-to-ask-an-admin
  (async done
         (with-graph [graphs.view/people] (signed-in (assoc ada :user/role :member) {}) done
           (fn [body]
             (-> (type-address! body "cy@athens.test")
                 (.then no-account!)
                 (.then (fn []
                          (is (str/includes? (text body) "No account has this address. An admin"))
                          (is (empty? (named body "button" "Make an invite link"))))))))))


(deftest where-people-sign-up-nobody-is-invited
  (async done
         (with-graph [graphs.view/people] (signed-in ada {:sign-up-enabled true}) done
           (fn [body]
             (-> (type-address! body "cy@athens.test")
                 (.then no-account!)
                 (.then (fn []
                          (is (str/includes? (text body) "cy@athens.test has no account here yet. They get one when they first sign in"))
                          (is (empty? (named body "button" "Make an invite link"))))))))))


;; Groups

(def ^:private with-groups
  (assoc book
         :groups [{:uid "g1" :name "dnd" :people 1}]
         :people [{:uid "u-ada9" :displayName "Ada" :role "owner" :fromGroups []}
                  {:uid "bo" :displayName "Bo" :role "member" :fromGroups ["dnd"]}]))


(deftest the-groups-of-a-graph
  (async done
         (with-graph [graphs.view/people] (signed-in (assoc ada :user/role :member) {:groups-enabled true}) done
           (fn [body]
             (-> (tell! "/groups" [{:name "dnd"} {:name "readers"}])
                 (.then #(click! body " Add a group"))
                 (.then #(click! body "readers"))
                 (.then (fn []
                          (is (= [:post "/graphs/k7m2/groups" {:name "readers"}] (last (request))))
                          (refuse! "/graphs/k7m2/groups" "You are not in this group.")))
                 (.then (fn []
                          (is (= ["You are not in this group."] (map text (all body "[role=alert]"))))
                          (tell! "/graphs/k7m2/groups" with-groups)))
                 (.then (fn []
                          (is (str/includes? (text body) "dnd1 person"))
                          (is (str/includes? (text body) "BoFrom dnd"))
                          (is (empty? (named body "button" "readers")) "the choice is closed")
                          (.click (first (all body "button[aria-label='Remove the group dnd']")))
                          (tick)))
                 (.then #(click! body "Remove"))
                 (.then (fn []
                          (is (= [:delete "/graphs/k7m2/groups/g1" nil] (last (request))))
                          (tell! "/graphs/k7m2/groups/g1" book)))
                 (.then #(is (not (str/includes? (text body) "dnd")))))))))


(deftest choosing-from-the-groups-of-a-directory
  (async done
         (with-graph [graphs.view/people] (signed-in ada {:groups-enabled true :directory-enabled true}) done
           (fn [body]
             (is (not-any? #(= "/groups" (:path %)) @asked) "an admin does not need their own")
             (-> (tell! "/admin/groups" [{:name "Board"} {:name "Staff"}])
                 (.then #(click! body " Add a group"))
                 (.then #(set!* (first (all body "input[type=search]")) "sta"))
                 (.then (fn []
                          (is (empty? (named body "button" "Board")))
                          (click! body "Staff")))
                 (.then #(is (= [:post "/graphs/k7m2/groups" {:name "Staff"}] (last (request))))))))))


(deftest groups-of-a-directory-are-not-for-everyone
  (async done
         (with-graph [graphs.view/people] (signed-in (assoc ada :user/role :member) {:groups-enabled true :directory-enabled true}) done
           (fn [_]
             (is (not-any? #(= "/admin/groups" (:path %)) @asked))
             (is (some #(= "/groups" (:path %)) @asked) "a member chooses from their own")))))


(deftest groups-are-for-owners-where-they-are-used
  (async done
         (with-graph [graphs.view/people] (signed-in) done
           (fn [body]
             (is (empty? (all body "[aria-label=Groups]")) "a server without groups")
             (is (not-any? #(= "/groups" (:path %)) @asked) "nor does it ask for them")
             (swap! rf-db/app-db session/signed-in {:user ada :groups-enabled true})
             (-> (tick)
                 (.then (fn []
                          (is (= 1 (count (all body "[aria-label=Groups]"))))
                          (is (some #(= "/groups" (:path %)) @asked))
                          (rf/dispatch (graphs/load))
                          (tick)))
                 (.then #(tell! "/graphs" [(assoc book :role "member")]))
                 (.then #(is (empty? (all body "[aria-label=Groups]")) "a member")))))))


(deftest agents-and-refusals
  (async done
         (with-graph [graphs.view/agents] (signed-in) done
           (fn [body]
             (-> (set!* (first (all body "select")) "write")
                 (.then (fn []
                          (is (= [:put "/graphs/k7m2/agents" {:access "write"}] (last (request))))
                          (refuse! "/graphs/k7m2/agents" "Not now.")))
                 (.then (fn []
                          (is (= ["Not now."] (map text (all body "[role=alert]"))))
                          (is (= "none" (.-value (first (all body "select")))))
                          (tell! "/graphs/k7m2/agents" (assoc book :agentAccess "write"))))
                 (.then #(is (= [:write] (map :agents (graphs/all))))))))))


(deftest the-name-and-the-color
  (async done
         (with-graph [graphs.view/look] (signed-in) done
           (fn [body]
             (.click (first (all body "input[aria-label=green]")))
             (-> (tick)
                 (.then (fn []
                          (is (= [:patch "/graphs/k7m2" {:color "green"}] (last (request))))
                          (set!* (first (all body "input[maxlength]")) "Readers")))
                 (.then (fn []
                          (.dispatchEvent (first (all body "input[maxlength]")) (js/FocusEvent. "focusout" #js {:bubbles true}))
                          (tick)))
                 (.then #(is (= [:patch "/graphs/k7m2" {:name "Readers"}] (last (request))))))))))


(deftest what-an-admin-sees
  (async done
         (stage (signed-in) [] done
                (fn []
                  (drawn [graphs.view/card]
                         (fn [el]
                           (-> (tick)
                               (.then #(tell! "/admin/graphs"
                                              [{:uid "a" :name "Athens" :color "blue" :owners [{:uid "u-ada9" :displayName "Ada"}] :blocks 4210}
                                               {:uid "b" :name "Lost" :color "red" :owners [] :blocks 1}]))
                               (.then (fn []
                                        (is (str/includes? (text el) "Ada · 4,210 blocks"))
                                        (is (str/includes? (text el) "No owner · 1 block"))
                                        (answer! "/admin/users" [ada])))
                               (.then #(set!* (first (all el "select")) "u-ada9"))
                               (.then (fn []
                                        (is (= [:put "/admin/graphs/b/owner" {:user "u-ada9"}] (last (request))))
                                        (refuse! "/admin/graphs/b/owner" "This person is not in the graph.")))
                               (.then #(is (str/includes? (text el) "This person is not in the graph."))))))))))


(deftest an-admin-sees-which-graphs-are-closed-to-them
  (async done
         (with-graph [graphs.view/card] (signed-in) done
           (fn [el]
             (-> (tell! "/admin/graphs" [(assoc book :owners [{:uid "u-ada9" :displayName "Ada"}] :blocks 2)
                                         {:uid "b" :name "Theirs" :color "red" :owners [{:uid "bo" :displayName "Bo"}] :blocks 1}])
                 (.then (fn []
                          (let [locks (all el "[aria-label='Not open to you']")]
                            (is (= 1 (count locks)))
                            (is (str/includes? (text (.-parentElement (first locks))) "Theirs"))))))))))


(deftest deleting-the-graph
  (async done
         (with-graph [graphs.view/look] (signed-in) done
           (fn [body]
             (-> (click! body "Delete this graph")
                 (.then #(set!* (last (all body "input:not([type=radio])")) "Book Club"))
                 (.then #(click! body "Delete for good"))
                 (.then (fn []
                          (is (= [:delete "/graphs/k7m2"] (take 2 (last (request)))))
                          (refuse! "/graphs/k7m2" "Not now.")))
                 (.then (fn []
                          (is (= ["Not now."] (map text (all body "[role=alert]"))))
                          (is (not (.-disabled (first (named body "button" "Delete for good")))) "it can be tried again"))))))))


(deftest only-an-owner-can-delete-the-graph
  (async done
         (with-graph [graphs.view/look] (signed-in) done
           (fn [body]
             (let [shows! (fn [graph]
                            (rf/dispatch (graphs/load))
                            (-> (tick)
                                (.then #(tell! "/graphs" [graph]))
                                (.then #(named body "button" "Delete this graph"))))]
               (-> (shows! book)
                   (.then #(is (= 1 (count %))))
                   (.then #(shows! (assoc book :role "member")))
                   (.then (fn [buttons]
                            (is (str/includes? (text body) "Book Club"))
                            (is (empty? buttons))))))))))
