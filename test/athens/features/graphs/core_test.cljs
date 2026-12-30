(ns athens.features.graphs.core-test
  "What the graphs of a person promise. Uses only the public functions, and plays the
  server."
  (:require
    [athens.features.graphs.core :as graphs]
    [athens.features.session.core :as session]
    [cljs.test                   :refer-macros [deftest is testing use-fixtures]]
    [day8.re-frame.test          :as rf-test]
    [re-frame.core               :as rf]))


(def ^:private asked (atom nil))
(def ^:private said (atom nil))


(def ^:private notes
  {:uid "first" :name "Athens" :color "blue" :role "member" :address "/" :agentAccess "write"
   :people [{:uid "me" :displayName "Daniel" :role "member"}
            {:uid "a" :displayName "Ann" :role "owner"}
            {:uid "b" :displayName "Bo" :role "member"}]})


(def ^:private book
  {:uid "k7m2" :name "Book Club" :color "red" :role "owner" :address "/g/k7m2/" :agentAccess "none"
   :people [{:uid "me" :displayName "Daniel" :role "owner"} {:uid "a" :displayName "Ann" :role "member"}]})


(def ^:private diary
  {:uid "d1" :name "Diary" :color "teal" :role "owner" :address "/g/d1/" :agentAccess "read"
   :people [{:uid "me" :displayName "Daniel" :role "owner"}]})


(rf/reg-event-db ::start (fn [_ _] (session/account-changed {} {:user/uid "me"})))


(defn- answer!
  [json]
  (let [{:keys [read all? on-success]} @asked]
    (rf/dispatch (conj on-success (if all? (mapv read json) (read json))))))


(defn- with-graphs
  "Calls `f` at the address of the server, signed in, with the answers of the server in the
  hands of the test."
  [at json f]
  (let [before (str (.. js/window -location -pathname) (.. js/window -location -hash))]
    (rf-test/run-test-sync
      (rf/reg-fx :api #(reset! asked %))
      (rf/reg-fx :toast #(reset! said (js->clj % :keywordize-keys true)))
      (.replaceState js/history nil "" at)
      (try
        (rf/dispatch [::start])
        (rf/dispatch (graphs/load))
        (when json (answer! json))
        (f)
        (finally (.replaceState js/history nil "" before))))))


(use-fixtures :each
  {:before #(do (reset! asked nil) (reset! said nil) (.removeItem js/localStorage "athens/graphs"))
   :after  #(.removeItem js/localStorage "athens/graphs")})


(deftest the-list
  (testing "is nil before the server has said"
    (with-graphs "/" nil
      #(do (is (= "/graphs" (:path @asked)))
           (is (nil? (graphs/all)))
           (is (false? (graphs/closed?))))))
  (testing "says who is in each, and which one is open"
    (with-graphs "/g/k7m2/" [notes book diary]
      #(is (= [["Athens" :blue :member "3 people" false]
               ["Book Club" :red :owner "You and Ann" true]
               ["Diary" :teal :owner "Only you" false]]
              (map (juxt :name :color :role :people :here?) (graphs/all))))))
  (testing "says what everyone is in a graph, and what your agents may do"
    (with-graphs "/g/k7m2/" [notes book]
      (fn []
        (is (= [:write :none] (map :agents (graphs/all))))
        (is (= [{:uid "me" :name "Daniel" :role :owner :me? true}
                {:uid "a" :name "Ann" :role :member :me? false}]
               (:everyone (second (graphs/all)))))))))


(deftest agents-in-the-open-graph
  (testing "may read it when the person lets them read, or read and write"
    (with-graphs "/" [notes book diary] #(is (true? (graphs/open-to-agents?))))
    (with-graphs "/g/d1/" [notes book diary] #(is (true? (graphs/open-to-agents?)))))
  (testing "may not when the person does not, or before the server has said"
    (with-graphs "/g/k7m2/" [notes book diary] #(is (false? (graphs/open-to-agents?))))
    (with-graphs "/" nil #(is (false? (graphs/open-to-agents?))))
    (is (false? (graphs/open-to-agents? {})))))


(deftest the-color-of-the-page
  (testing "is that of the open graph"
    (with-graphs "/g/k7m2/" [notes book]
      #(is (= "var(--chakra-colors-graph\\.red)"
              (.. js/document -documentElement -style (getPropertyValue "--graph-color")))))))


(deftest a-closed-graph
  (testing "is one that is not in the list"
    (with-graphs "/g/gone/" [notes book] #(is (true? (graphs/closed?))))
    (with-graphs "/g/k7m2/" [notes book] #(is (false? (graphs/closed?)))))
  (testing "is the first one for someone who is in none"
    (with-graphs "/" [] #(is (true? (graphs/closed?)))))
  (testing "is not the first one for someone who is in another: the browser goes there"
    (let [gone-to (atom nil)]
      (with-graphs "/" nil
        (fn []
          (rf/reg-fx :athens.features.graphs.impl.known/replace-address! #(reset! gone-to %))
          (answer! [book diary])
          (is (false? (graphs/closed?)))
          (is (= "/g/k7m2/" @gone-to)))))))


(deftest matching
  (with-graphs "/" [notes book diary]
    #(do
       (testing "finds a part of the name in any case"
         (is (= ["Book Club"] (map :name (graphs/matching " book "))))
         (is (= ["Book Club"] (map :name (graphs/matching "CLUB")))))
       (testing "leaves out the graph that is open"
         (is (empty? (graphs/matching "athens"))))
       (testing "finds nothing for a blank text"
         (is (empty? (graphs/matching " ")))
         (is (empty? (graphs/matching nil)))))))


(deftest here
  (with-graphs "/g/k7m2/" [notes book diary]
    #(testing "is the graph that is open"
       (is (= "Book Club" (:name (graphs/here))))))
  (with-graphs "/g/gone/" [notes book]
    #(testing "is nil when that is not in the list"
       (is (nil? (graphs/here))))))


(defn- refuse!
  [detail]
  (rf/dispatch (conj (:on-failure @asked) {:status 400 :body {:detail detail}})))


(deftest making-a-graph
  (with-graphs "/g/k7m2/" [notes book]
    (fn []
      (testing "starts with a form that is closed at first"
        (is (false? (graphs/making?)))
        (graphs/show-form! true)
        (is (true? (graphs/making?))))
      (testing "leaves the form open when the server refuses, and says why"
        (graphs/make! {:name "Diary" :color :teal})
        (is (= [:post "/graphs" {:name "Diary" :color :teal}] ((juxt :method :path :body) @asked)))
        (refuse! "Too long.")
        (is (true? (graphs/making?)))
        (is (= "Too long." (:description @said)))
        (is (= ["Athens" "Book Club"] (map :name (graphs/all)))))
      (testing "is given up with false"
        (graphs/show-form! false)
        (is (false? (graphs/making?)))))))


(deftest changing-a-graph
  (with-graphs "/g/k7m2/" [notes book]
    (fn []
      (testing "sends only what is given"
        (graphs/change! "k7m2" {:name "Readers"})
        (is (= [:patch "/graphs/k7m2" {:name "Readers"}] ((juxt :method :path :body) @asked)))
        (answer! (assoc book :name "Readers"))
        (is (= ["Athens" "Readers"] (map :name (graphs/all))))
        (graphs/change! "k7m2" {:color (last graphs/colors)})
        (is (= {:color :brown} (:body @asked))))
      (testing "changes nothing when the server refuses, and says why"
        (refuse! "Not yours.")
        (is (= "Not yours." (:description @said)))
        (is (= ["Athens" "Readers"] (map :name (graphs/all))))))))


(deftest opening
  (testing "the graph that is open changes nothing"
    ;; Another one is a page load, which the browser test graphs.spec.ts follows.
    (with-graphs "/g/k7m2/" [notes book]
      #(do (graphs/open! "/g/k7m2/")
           (is (= "/g/k7m2/" (.. js/window -location -pathname)))))))


(deftest going-to-the-last-graph
  (testing "does not happen when the first graph was the last one"
    (with-graphs "/" [notes book]
      #(is (false? (graphs/go-to-last!)))))
  (testing "does not happen for a link to a page"
    (with-graphs "/g/k7m2/" [notes book] (fn []))
    (with-graphs "/#/page/abc" nil
      #(is (false? (graphs/go-to-last!))))))
