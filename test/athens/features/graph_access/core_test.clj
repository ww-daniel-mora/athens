(ns athens.features.graph-access.core-test
  (:require
    [athens.features.accounts.core                :as accounts]
    [athens.features.graph-access.core            :as graph-access]
    [athens.self-hosted.secure-store-test-helpers :as helpers]
    [clojure.test                                 :refer [deftest is testing]]
    [next.jdbc                                    :as jdbc]
    [next.jdbc.result-set                         :as result-set])
  (:import
    (clojure.lang
      ExceptionInfo)))


(defn- refused
  [f]
  (try (f) nil (catch ExceptionInfo ex (:refused (ex-data ex)))))


(defn- rows
  [store sql]
  (jdbc/execute! (:datasource store) [sql] {:builder-fn result-set/as-unqualified-kebab-maps}))


(defn- sql!
  [store & statement]
  (jdbc/execute! (:datasource store) (vec statement)))


(defn- remove!
  [store uid]
  (jdbc/with-transaction [tx (:datasource store)]
                         (accounts/remove! tx "root" uid)))


(defn- with-people
  "A store with the admin `root` and the members `ann` and `bob`."
  [f]
  (helpers/with-store
    (fn [store]
      (helpers/insert-account! store {:uid "root" :email "root@example.com" :display-name "Root" :role :admin})
      (helpers/insert-account! store {:uid "ann" :email "ann@example.com" :display-name "Ann"})
      (helpers/insert-account! store {:uid "bob" :email "bob@example.com" :display-name "Bob"})
      (f store))))


(defn- make!
  [store uid graph-name]
  (graph-access/make! store uid "athens" {:name graph-name :color :green}))


(defn- add-member!
  [store graph-uid user-uid]
  (sql! store "INSERT INTO graph_members (graph_uid, user_uid, role, added_at) VALUES (?, ?, 'member', '2026-01-01T00:00:00Z')"
        graph-uid user-uid))


(deftest the-data
  (testing "the first graph and the colors"
    (is (= "first" graph-access/first-graph))
    (is (= [:blue :purple :green :red :teal :brown] graph-access/colors))))


(deftest making-a-graph
  (with-people
    (fn [store]
      (testing "returns a graph that only you are in, as its owner"
        (let [graph (graph-access/make! store "ann" "athens" {:name "  Recipes " :color "teal"})]
          (is (= {:graph/name   "Recipes"
                  :graph/color  :teal
                  :graph/role   :owner
                  :graph/people [{:user/uid "ann" :user/display-name "Ann"}]}
                 (dissoc graph :graph/uid :graph/created-at)))
          (is (re-matches #"[abcdefghijkmnpqrstuvwxyz23456789]{12}" (:graph/uid graph)))
          (is (some? (java.time.Instant/parse (:graph/created-at graph))))
          (testing "with a ledger named after the first one"
            (is (= {:ledger (str "athens-graph-" (:graph/uid graph))}
                   (graph-access/ledger store (:graph/uid graph) "ann"))))))
      (testing "each with its own uid"
        (is (= 5 (count (distinct (repeatedly 5 #(:graph/uid (make! store "ann" "Same"))))))))
      (testing "takes a name of 1 to 60 characters"
        (is (some? (make! store "ann" "a")))
        (is (some? (make! store "ann" (apply str (repeat 60 "a")))))
        (doseq [graph-name [nil "" "   " (apply str (repeat 61 "a"))]]
          (is (= :invalid-graph-name (refused #(make! store "ann" graph-name))) (pr-str graph-name))))
      (testing "refuses another color, after the name"
        (doseq [color [nil "pink" :Blue]]
          (is (= :invalid-graph-color (refused #(graph-access/make! store "ann" "athens" {:name "X" :color color})))
              (pr-str color)))
        (is (= :invalid-graph-name (refused #(graph-access/make! store "ann" "athens" {:name "" :color "pink"})))))
      (testing "refuses an account that is unknown or taken away, before the name"
        (is (= :not-active (refused #(make! store "nobody" ""))))
        (remove! store "bob")
        (is (= :not-active (refused #(make! store "bob" "X"))))))))


(deftest making-a-graph-is-whole
  (with-people
    (fn [store]
      (let [counts #(rows store "SELECT (SELECT count(*) FROM graphs) g, (SELECT count(*) FROM graph_members) m")
            before (counts)]
        (with-redefs [athens.features.graph-access.core/->graph (fn [& _] (throw (ex-info "broken" {})))]
          (is (thrown? Exception (make! store "ann" "X"))))
        (is (= before (counts)))))))


(deftest your-graphs
  (with-people
    (fn [store]
      (testing "are refused to an account that is unknown"
        (is (= :not-active (refused #(graph-access/mine store "nobody")))))
      (let [[z a m] (mapv #(make! store "ann" %) ["Zeta" "Alpha" "Mid"])
            _       (make! store "root" "Not hers")]
        (doseq [[graph created] [[a "2100-01-01T00:00:00Z"] [z "2102-01-01T00:00:00Z"] [m "2101-01-01T00:00:00Z"]]]
          (sql! store "UPDATE graphs SET created_at = ? WHERE graph_uid = ?" created (:graph/uid graph)))
        (add-member! store (:graph/uid m) "bob")
        (testing "are the ones you are in, the oldest first, each with its people and your role"
          (let [mine (graph-access/mine store "ann")]
            (is (= [graph-access/first-graph (:graph/uid a) (:graph/uid m) (:graph/uid z)] (mapv :graph/uid mine)))
            (is (= [:member :owner :owner :owner] (mapv :graph/role mine)))
            (is (= ["Ann" "Bob" "Root"] (mapv :user/display-name (:graph/people (first mine)))))
            (is (= ["Ann" "Bob"] (mapv :user/display-name (:graph/people (nth mine 2)))))
            (is (= #{:graph/uid :graph/name :graph/color :graph/role :graph/created-at :graph/people}
                   (set (keys (first mine))))))))
      (testing "are none for an account that is in none"
        (sql! store "DELETE FROM graph_members WHERE user_uid = 'bob'")
        (is (= [] (graph-access/mine store "bob"))))
      (testing "are refused to an account that was taken away"
        (remove! store "ann")
        (is (= :not-active (refused #(graph-access/mine store "ann"))))))))


(deftest changing-a-graph
  (with-people
    (fn [store]
      (let [uid   (:graph/uid (make! store "ann" "Old"))
            other (:graph/uid (make! store "ann" "Other"))
            shown (fn [graph-uid]
                    (some #(when (= graph-uid (:graph/uid %)) ((juxt :graph/name :graph/color) %))
                          (graph-access/mine store "ann")))]
        (add-member! store uid "bob")
        (testing "changes the name, the color or both, and leaves the rest"
          (is (= ["New" :green] ((juxt :graph/name :graph/color) (graph-access/change! store "ann" uid {:name " New "}))))
          (is (= ["New" :red] ((juxt :graph/name :graph/color) (graph-access/change! store "ann" uid {:color "red" :name nil}))))
          (is (= ["Both" :blue] ((juxt :graph/name :graph/color) (graph-access/change! store "ann" uid {:name "Both" :color :blue}))))
          (is (= ["Both" :blue] ((juxt :graph/name :graph/color) (graph-access/change! store "ann" uid {}))))
          (is (= ["Other" :green] (shown other))))
        (testing "is only for an owner of it, before the name is looked at"
          (is (= :owner-required (refused #(graph-access/change! store "bob" uid {:name ""})))))
        (testing "is not there for someone who is not in it, also an admin"
          (is (= :not-found (refused #(graph-access/change! store "root" uid {:name "X"}))))
          (is (= :not-found (refused #(graph-access/change! store "ann" "nothing" {:name "X"})))))
        (testing "refuses a bad name or color, and then changes nothing"
          (is (= :invalid-graph-name (refused #(graph-access/change! store "ann" uid {:name " " :color :red}))))
          (is (= :invalid-graph-color (refused #(graph-access/change! store "ann" uid {:name "X" :color "pink"}))))
          (is (= ["Both" :blue] (shown uid))))
        (testing "is whole"
          (with-redefs [athens.features.graph-access.core/->graph (fn [& _] (throw (ex-info "broken" {})))]
            (is (thrown? Exception (graph-access/change! store "ann" uid {:name "X"}))))
          (is (= ["Both" :blue] (shown uid))))
        (testing "is not there for an account that was taken away"
          (remove! store "ann")
          (is (= :not-found (refused #(graph-access/change! store "ann" uid {:name "X"})))))))))


(deftest who-is-in-a-graph
  (with-people
    (fn [store]
      (let [graph graph-access/first-graph]
        (helpers/insert-account! store {:uid "a2" :email "a2@example.com" :display-name "Bob"})
        (helpers/insert-account! store {:uid "zed" :email "zed@example.com" :display-name "Aaron"})
        (testing "is everyone in it, by display name"
          (is (= [["zed" "Aaron"] ["ann" "Ann"] ["a2" "Bob"] ["bob" "Bob"] ["root" "Root"]]
                 (mapv (juxt :user/uid :user/display-name) (graph-access/people store graph "ann"))))
          (is (= #{:user/uid :user/display-name} (set (keys (first (graph-access/people store graph "ann")))))))
        (testing "leaves out who was taken away"
          (remove! store "bob")
          (is (= ["zed" "ann" "a2" "root"] (mapv :user/uid (graph-access/people store graph "ann")))))
        (testing "is for someone who is in it"
          (is (= :not-found (refused #(graph-access/people store graph "nobody"))))
          (is (= :not-found (refused #(graph-access/people store graph "bob"))))
          (is (= :not-found (refused #(graph-access/people store "nothing" "ann"))))
          (is (= :not-found (refused #(graph-access/people store (:graph/uid (make! store "root" "X")) "ann")))))))))


(deftest being-in-a-graph
  (with-people
    (fn [store]
      (let [uid (:graph/uid (make! store "ann" "Hers"))]
        (testing "where it is kept, with nil for the first graph"
          (is (= {:ledger nil} (graph-access/ledger store graph-access/first-graph "bob")))
          (is (= {:ledger (str "athens-graph-" uid)} (graph-access/ledger store uid "ann"))))
        (testing "is nil and no for another, and for no graph"
          (doseq [[graph user] [[uid "bob"] [uid "root"] [uid "nobody"] ["nothing" "ann"] [(str uid "x") "ann"]]]
            (is (nil? (graph-access/ledger store graph user)) (pr-str graph user))
            (is (false? (graph-access/in? store graph user)) (pr-str graph user))))
        (testing "is looked up each time, and needs an active account"
          (is (true? (graph-access/in? store uid "ann")))
          (remove! store "ann")
          (is (false? (graph-access/in? store uid "ann")))
          (is (nil? (graph-access/ledger store uid "ann"))))))))


(deftest joining-the-first-graph
  (helpers/with-store
    (fn [store]
      (let [add!    (fn [tx uid role]
                      (accounts/add! tx {:uid uid :email (str uid "@example.com") :display-name uid :role role
                                         :password "a sufficiently long password"}))
            members #(rows store "SELECT graph_uid, user_uid, role, added_at FROM graph_members ORDER BY user_uid")]
        (testing "is part of the transaction"
          (is (thrown? ExceptionInfo
                (jdbc/with-transaction [tx (:datasource store)]
                                       (graph-access/join-first! tx (add! tx "ann" :member))
                                       (throw (ex-info "undo" {})))))
          (is (= [] (members))))
        (testing "puts an admin in as an owner, and anyone else as a member"
          (jdbc/with-transaction [tx (:datasource store)]
                                 (let [boss (add! tx "boss" :admin)
                                       cat' (add! tx "cat" :member)]
                                   (is (nil? (graph-access/join-first! tx boss)))
                                   (graph-access/join-first! tx cat')))
          (is (= [["first" "boss" "owner"] ["first" "cat" "member"]]
                 (mapv (juxt :graph-uid :user-uid :role) (members))))
          (is (= (:user/created-at (accounts/active store "boss")) (:added-at (first (members))))))))))
