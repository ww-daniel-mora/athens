(ns athens.features.graphs.view-test
  "What the form and the card for an admin do with a graph's people and agents."
  (:require
    [athens.card-stage            :refer [ada all answer! asked click! drawn named refuse! request set!* signed-in
                                          stage text tick]]
    [athens.features.graphs.core  :as graphs]
    [athens.features.graphs.view  :as graphs.view]
    [athens.lib.wire.core         :as wire]
    [cljs.test                    :refer-macros [async deftest is]]
    [clojure.string               :as str]
    [re-frame.core                :as rf]))


(def ^:private book
  {:uid "k7m2" :name "Book Club" :color "red" :role "owner" :address "/g/k7m2/" :agentAccess "none"
   :people [{:uid "u-ada9" :displayName "Ada" :role "owner"} {:uid "bo" :displayName "Bo" :role "member"}]})


(defn- tell!
  "Lets the server answer the newest request for `path` with this JSON."
  [path json]
  (let [{:keys [read all?] :or {read wire/internal}} (last (filter #(= path (:path %)) @asked))]
    (answer! path (if all? (mapv read json) (read json)))))


(defn- with-form
  "Draws the form for the graph and calls `f` with the page, as the form is a dialog."
  [db done f]
  (stage db [] done
         (fn []
           ;; The page of the tests is not that of the graph.
           (rf/reg-fx :athens.features.graphs.impl.known/replace-address! (constantly nil))
           (rf/dispatch (graphs/load))
           (-> (tick)
               (.then #(tell! "/graphs" [book]))
               (.then (fn []
                        (graphs/show-form! "k7m2")
                        (drawn [graphs.view/form]
                               (fn [_]
                                 (-> (tick)
                                     (.then #(f js/document.body))
                                     (.then #(graphs/show-form! nil))
                                     (.then tick))))))))))


(defn- type-address!
  [body address]
  (-> (click! body " Add a person")
      (.then #(set!* (first (all body "input[type=email]")) address))
      (.then #(click! body "Add"))))


(deftest adding-a-person
  (async done
         (with-form (signed-in) done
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
         (with-form (signed-in) done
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
         (with-form (signed-in (assoc ada :user/role :member) {}) done
           (fn [body]
             (-> (type-address! body "cy@athens.test")
                 (.then no-account!)
                 (.then (fn []
                          (is (str/includes? (text body) "No account has this address. An admin"))
                          (is (empty? (named body "button" "Make an invite link"))))))))))


(deftest agents-and-refusals
  (async done
         (with-form (signed-in) done
           (fn [body]
             (-> (tick)
                 (.then (fn []
                          (.click (second (all body "section[aria-label='AI agents'] input")))
                          (tick)))
                 (.then (fn []
                          (is (= [:put "/graphs/k7m2/agents" {:access "write"}] (last (request))))
                          (refuse! "/graphs/k7m2/agents" "Not now.")))
                 (.then (fn []
                          (is (str/includes? (text body) "Not now."))
                          (tell! "/graphs/k7m2/agents" (assoc book :agentAccess "write"))))
                 (.then #(is (= [:write] (map :agents (graphs/all))))))))))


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
