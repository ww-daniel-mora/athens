(ns athens.features.graph-access.core-test
  (:require
    [athens.features.accounts.core                :as accounts]
    [athens.features.graph-access.core            :as graph-access]
    [athens.features.provider-groups.core         :as provider-groups]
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


(defn- email
  [uid]
  (str uid "@example.com"))


(defn- shared!
  "The uid of a new graph of Ann's with Bob in it."
  [store graph-name]
  (let [uid (:graph/uid (make! store "ann" graph-name))]
    (graph-access/add-person! store "ann" uid (email "bob"))
    uid))


(defn- roles
  "Who is in the graph, for someone who is."
  [store user-uid graph-uid]
  (some #(when (= graph-uid (:graph/uid %))
           (into {} (map (juxt :user/uid :graph/role)) (:graph/people %)))
        (graph-access/mine store user-uid)))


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
                  :graph/agent-access :none
                  :graph/groups []
                  :graph/people [{:user/uid "ann" :user/display-name "Ann" :user/photo nil :graph/role :owner :graph/from-groups []}]}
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
        (graph-access/add-person! store "ann" (:graph/uid m) (email "bob"))
        (testing "are the ones you are in, the oldest first, each with its people and your role"
          (let [mine (graph-access/mine store "ann")]
            (is (= [graph-access/first-graph (:graph/uid a) (:graph/uid m) (:graph/uid z)] (mapv :graph/uid mine)))
            (is (= [:member :owner :owner :owner] (mapv :graph/role mine)))
            (is (= ["Ann" "Bob" "Root"] (mapv :user/display-name (:graph/people (first mine)))))
            (is (= ["Ann" "Bob"] (mapv :user/display-name (:graph/people (nth mine 2)))))
            (is (= #{:graph/uid :graph/name :graph/color :graph/role :graph/agent-access :graph/created-at :graph/people}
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
        (graph-access/add-person! store "ann" uid (email "bob"))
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
          (is (= #{:user/uid :user/display-name :user/photo} (set (keys (first (graph-access/people store graph "ann")))))))
        (testing "comes with the id of the photo of those who have one"
          (accounts/put-photo! store "ann" {:id "p-ann" :jpeg (byte-array 1)})
          (accounts/put-photo! store "root" {:id "p-root" :jpeg (byte-array 1)})
          (is (= [["zed" nil] ["ann" "p-ann"] ["a2" nil] ["bob" nil] ["root" "p-root"]]
                 (mapv (juxt :user/uid :user/photo) (graph-access/people store graph "ann")))))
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


(deftest joining-a-graph
  (helpers/with-store
    (fn [store]
      (let [add!    (fn [tx uid role]
                      (accounts/add! tx {:uid uid :email (email uid) :display-name uid :role role
                                         :password "a sufficiently long password"}))
            members #(rows store "SELECT graph_uid, user_uid, role, added_at, agent_access FROM graph_members ORDER BY user_uid")
            shown   (juxt :graph-uid :user-uid :role :agent-access)]
        (testing "is part of the transaction"
          (is (thrown? ExceptionInfo
                (jdbc/with-transaction [tx (:datasource store)]
                                       (graph-access/join! tx graph-access/first-graph (add! tx "ann" :member))
                                       (throw (ex-info "undo" {})))))
          (is (= [] (members))))
        (testing "makes an admin an owner of the first graph, and anyone else a member"
          (jdbc/with-transaction [tx (:datasource store)]
                                 (let [boss (add! tx "boss" :admin)
                                       cat' (add! tx "cat" :member)]
                                   (is (nil? (graph-access/join! tx graph-access/first-graph boss)))
                                   (graph-access/join! tx graph-access/first-graph cat')))
          (is (= [["first" "boss" "owner" "write"] ["first" "cat" "member" "write"]] (mapv shown (members))))
          (is (= (:user/created-at (accounts/active store "boss")) (:added-at (first (members))))))
        (testing "makes everyone a member of another one, where no agent of theirs may do anything"
          (let [uid (:graph/uid (make! store "cat" "Hers"))]
            (jdbc/with-transaction [tx (:datasource store)]
                                   (graph-access/join! tx uid (add! tx "admin2" :admin)))
            (is (= [uid "admin2" "member" "none"] (shown (first (members)))))))))))


(deftest what-agents-may-do
  (with-people
    (fn [store]
      (let [uid    (shared! store "Shared")
            access (fn [graph-uid] (mapv #(graph-access/agent-access store graph-uid %) ["ann" "bob" "root"]))]
        (testing "is everything in the first graph and nothing in a new one, until someone says so"
          (is (= [:write :write :write] (access graph-access/first-graph)))
          (is (= [:none :none nil] (access uid))))
        (testing "is for each person to say about their own, also for one who is no owner"
          (is (= :read (:graph/agent-access (graph-access/let-agents! store "bob" uid "read"))))
          (is (= [:none :read nil] (access uid)))
          (is (= :write (:graph/agent-access (graph-access/let-agents! store "ann" uid :write))))
          (is (= [:write :read nil] (access uid)))
          (graph-access/let-agents! store "bob" graph-access/first-graph :none)
          (is (= [:write :none :write] (access graph-access/first-graph)))
          (is (= {"ann" :owner "bob" :member} (roles store "ann" uid)) "and leaves the roles alone"))
        (testing "is refused for another word, and for whoever is not in the graph"
          (is (= :invalid-agent-access (refused #(graph-access/let-agents! store "bob" uid "all"))))
          (is (= :invalid-agent-access (refused #(graph-access/let-agents! store "bob" uid ""))))
          (is (= :not-found (refused #(graph-access/let-agents! store "root" uid :read)))))
        (testing "is nothing to ask about for no graph and for an account that was taken away"
          (is (nil? (graph-access/agent-access store "nothing" "ann")))
          (remove! store "bob")
          (is (= [:write nil nil] (access uid))))))))


(deftest adding-a-person
  (with-people
    (fn [store]
      (let [uid (:graph/uid (make! store "ann" "Hers"))]
        (testing "puts them in as a member, by the address of their account"
          (let [graph (graph-access/add-person! store "ann" uid " BOB@example.com ")]
            (is (= [uid "Hers" :owner] ((juxt :graph/uid :graph/name :graph/role) graph)))
            (is (= [{:user/uid "ann" :user/display-name "Ann" :user/photo nil :graph/role :owner :graph/from-groups []}
                    {:user/uid "bob" :user/display-name "Bob" :user/photo nil :graph/role :member :graph/from-groups []}]
                   (:graph/people graph))))
          (is (graph-access/in? store uid "bob")))
        (testing "is refused when they are in it, or nobody has that address"
          (is (= :in-graph (refused #(graph-access/add-person! store "ann" uid (email "bob")))))
          (is (= :no-account (refused #(graph-access/add-person! store "ann" uid (email "nobody")))))
          (is (= :invalid-email (refused #(graph-access/add-person! store "ann" uid "bob")))))
        (testing "is for an owner, and says nothing about the address to anyone else"
          (is (= :owner-required (refused #(graph-access/add-person! store "bob" uid (email "nobody")))))
          (is (= :not-found (refused #(graph-access/add-person! store "root" uid (email "root"))))))
        (testing "is refused for an account that was taken away"
          (remove! store "bob")
          (is (= :no-account (refused #(graph-access/add-person! store "ann" uid (email "bob"))))))))))


(deftest changing-a-role
  (with-people
    (fn [store]
      (let [uid (shared! store "Shared")]
        (testing "is for an owner"
          (is (= :owner-required (refused #(graph-access/change-role! store "bob" uid "bob" :owner))))
          (is (= :not-found (refused #(graph-access/change-role! store "root" uid "root" :owner)))))
        (testing "never leaves the graph without an owner"
          (is (= :last-owner (refused #(graph-access/change-role! store "ann" uid "ann" :member))))
          (is (= {"ann" :owner "bob" :member} (roles store "ann" uid))))
        (testing "makes an owner, who can do what the first one can"
          (is (= #{:owner} (set (map :graph/role (:graph/people (graph-access/change-role! store "ann" uid "bob" "owner"))))))
          (is (= :member (:graph/role (graph-access/change-role! store "ann" uid "ann" :member))) "also about oneself")
          (is (= {"ann" :member "bob" :owner} (roles store "ann" uid))))
        (testing "leaves what their agents may do alone"
          (graph-access/let-agents! store "ann" uid :read)
          (graph-access/change-role! store "bob" uid "ann" :owner)
          (is (= :read (graph-access/agent-access store uid "ann"))))
        (testing "is refused for another role, and for someone who is not in the graph"
          (is (= :invalid-role (refused #(graph-access/change-role! store "ann" uid "bob" :admin))))
          (is (= :not-in-graph (refused #(graph-access/change-role! store "ann" uid "root" :owner)))))
        (testing "an owner whose account was taken away does not count"
          (remove! store "bob")
          (is (= :last-owner (refused #(graph-access/change-role! store "ann" uid "ann" :member)))))))))


(deftest taking-a-person-out
  (with-people
    (fn [store]
      (let [uid   (shared! store "Shared")
            other (shared! store "Other")]
        (testing "is for an owner, and for everyone about themselves"
          (is (= :owner-required (refused #(graph-access/remove-person! store "bob" uid "ann"))))
          (is (= :not-found (refused #(graph-access/remove-person! store "root" uid "bob"))))
          (is (= :not-found (refused #(graph-access/remove-person! store "root" uid "root")))))
        (testing "returns who is left, and leaves their other graphs alone"
          (is (= [{:user/uid "ann" :user/display-name "Ann" :user/photo nil}] (graph-access/remove-person! store "ann" uid "bob")))
          (is (false? (graph-access/in? store uid "bob")))
          (is (true? (graph-access/in? store other "bob")))
          (is (= ["ann"] (mapv :user/uid (graph-access/remove-person! store "bob" other "bob")))))
        (testing "is refused for someone who is not in it, and for the only owner"
          (is (= :not-in-graph (refused #(graph-access/remove-person! store "ann" uid "bob"))))
          (is (= :last-owner (refused #(graph-access/remove-person! store "ann" uid "ann")))))
        (testing "works for an owner when there is another"
          (graph-access/add-person! store "ann" uid (email "bob"))
          (graph-access/change-role! store "ann" uid "bob" :owner)
          (is (= ["bob"] (mapv :user/uid (graph-access/remove-person! store "ann" uid "ann")))))
        (testing "works for a member of a graph that has no owner any more"
          (graph-access/add-person! store "bob" uid (email "ann"))
          (remove! store "bob")
          (is (= [] (graph-access/remove-person! store "ann" uid "ann"))))))))


(deftest only-an-owner-of-a-graph
  (with-people
    (fn [store]
      (let [uid (shared! store "Shared")
            ask (fn [user graph]
                  (refused #(jdbc/with-transaction [tx (:datasource store)]
                                                   (graph-access/require-owner! tx graph user))))]
        (is (nil? (ask "ann" uid)))
        (is (= :owner-required (ask "bob" uid)))
        (is (= :not-found (ask "root" uid) (ask "ann" "nothing")))))))


(deftest every-graph-for-an-admin
  (with-people
    (fn [store]
      (let [uid (shared! store "Shared")]
        (testing "says who owns each, the oldest first, and not who else is in it"
          (let [[first' shared :as all] (graph-access/all store "root")]
            (is (= 2 (count all)))
            (is (= {:graph/uid "first" :graph/name "Athens" :graph/color :blue :graph/ledger nil
                    :graph/owners [{:user/uid "root" :user/display-name "Root" :user/photo nil}]}
                   (dissoc first' :graph/created-at)))
            (is (= {:graph/uid uid :graph/name "Shared" :graph/color :green :graph/ledger (str "athens-graph-" uid)
                    :graph/owners [{:user/uid "ann" :user/display-name "Ann" :user/photo nil}]}
                   (dissoc shared :graph/created-at)))
            (is (every? (comp some? :graph/created-at) all))))
        (testing "is for an admin"
          (is (= :admin-required (refused #(graph-access/all store "ann"))))
          (is (= :not-active (refused #(graph-access/all store "nobody")))))))))


(deftest naming-an-owner
  (with-people
    (fn [store]
      (let [uid  (shared! store "Shared")
            name-owner! (fn [user graph person] (refused #(graph-access/name-owner! store user graph person)))]
        (testing "is refused while the graph has one"
          (is (= :has-owner (name-owner! "root" uid "bob"))))
        (remove! store "ann")
        (testing "is for an admin, who cannot let anyone in, themselves included"
          (is (= [] (:graph/owners (second (graph-access/all store "root")))))
          (is (= :admin-required (name-owner! "bob" uid "bob")))
          (is (= :not-in-graph (name-owner! "root" uid "root")))
          (is (= :not-in-graph (name-owner! "root" uid "ann")) "nor someone whose account was taken away")
          (is (= :not-found (name-owner! "root" "nothing" "bob"))))
        (testing "makes someone who is in the graph its owner"
          (is (= [{:user/uid "bob" :user/display-name "Bob" :user/photo nil}]
                 (:graph/owners (graph-access/name-owner! store "root" uid "bob"))))
          (is (= {"bob" :owner} (roles store "bob" uid))))))))


(defn- delete!
  [store user-uid graph-uid]
  (jdbc/with-transaction [tx (:datasource store)]
                         (graph-access/delete! tx graph-uid user-uid)))


(deftest deleting-a-graph
  (with-people
    (fn [store]
      (let [uid   (shared! store "Secret plans")
            other (shared! store "Other")]
        (testing "is only for an owner of it, and never for the first graph"
          (is (= :owner-required (refused #(delete! store "bob" uid))))
          (is (= :not-found (refused #(delete! store "root" uid))) "an admin who is not in it")
          (is (= :not-found (refused #(delete! store "ann" "nothing"))))
          (is (= :first-graph (refused #(delete! store "root" graph-access/first-graph))))
          (is (= :owner-required (refused #(delete! store "ann" graph-access/first-graph))))
          (is (= [] (graph-access/to-erase store))))
        (testing "takes it from everyone, and leaves their other graphs"
          (is (nil? (delete! store "ann" uid)))
          (is (= [["first" other] ["first" other]]
                 (map #(mapv :graph/uid (graph-access/mine store %)) ["ann" "bob"])))
          (is (= {"ann" :owner "bob" :member} (roles store "bob" other)))
          (is (nil? (graph-access/ledger store uid "ann")))
          (is (nil? (graph-access/agent-access store uid "ann"))))
        (testing "leaves nothing of it for an admin either, and does not keep its name"
          (is (= ["first" other] (mapv :graph/uid (graph-access/all store "root"))))
          (is (= :not-found (refused #(graph-access/name-owner! store "root" uid "ann"))))
          (is (= [] (rows store "SELECT * FROM graphs WHERE name = 'Secret plans'"))))
        (testing "cannot be done twice"
          (is (= :not-found (refused #(delete! store "ann" uid)))))
        (testing "tells what there is to erase, the first deleted first, until it is erased"
          (delete! store "ann" other)
          (is (= [{:graph/uid uid :graph/ledger (str "athens-graph-" uid)}
                  {:graph/uid other :graph/ledger (str "athens-graph-" other)}]
                 (graph-access/to-erase store)))
          (is (nil? (graph-access/erased! store uid)))
          (is (= [other] (mapv :graph/uid (graph-access/to-erase store)))))))))


(deftest erasing-is-only-for-a-deleted-graph
  (with-people
    (fn [store]
      (let [uid (shared! store "Diary")]
        (graph-access/erased! store uid)
        (is (= "Diary" (:graph/name (second (graph-access/mine store "ann")))))
        (delete! store "ann" uid)
        (is (= [uid] (mapv :graph/uid (graph-access/to-erase store))))))))


(defn- entry
  "What Ann sees of someone in the graph: the role, and the groups they are in it through."
  [graph uid]
  (some #(when (= uid (:user/uid %)) ((juxt :graph/role :graph/from-groups) %)) (:graph/people graph)))


(defn- with-group
  "A graph of Ann's that the group `dnd` may use. Bob is in it, and Ann is not."
  [f]
  (with-people
    (fn [store]
      (let [uid (:graph/uid (make! store "ann" "Campaign"))]
        (provider-groups/remember! store "bob" ["dnd" "family"])
        (provider-groups/remember! store "ann" ["dnd"])
        (f store uid (graph-access/add-group! store "ann" uid "dnd"))))))


(deftest letting-a-group-in
  (with-group
    (fn [store uid graph]
      (testing "puts everyone in it in the graph, as members, and says who and why"
        (is (= [{:group/name "dnd" :group/people 2}] (map #(dissoc % :group/uid) (:graph/groups graph))))
        (is (= [:owner ["dnd"]] (entry graph "ann")))
        (is (= [:member ["dnd"]] (entry graph "bob")))
        (is (nil? (entry graph "root")))
        (is (graph-access/in? store uid "bob"))
        (is (= (graph-access/ledger store uid "ann") (graph-access/ledger store uid "bob")))
        (is (= [{:user/uid "ann" :user/display-name "Ann" :user/photo nil} {:user/uid "bob" :user/display-name "Bob" :user/photo nil}]
               (graph-access/people store uid "bob")))
        (is (= :owner-required (refused #(graph-access/change! store "bob" uid {:name "Mine"})))))
      (testing "says nothing of groups to a member"
        (let [seen (last (graph-access/mine store "bob"))]
          (is (= uid (:graph/uid seen)))
          (is (= :member (:graph/role seen)))
          (is (not (contains? seen :graph/groups)))
          (is (not-any? #(contains? % :graph/from-groups) (:graph/people seen)))))
      (testing "leaves other graphs alone"
        (let [other (:graph/uid (make! store "ann" "Other"))]
          (is (not (graph-access/in? store other "bob")))
          (is (= [["first" "Athens"] [uid "Campaign"]] (map (juxt :graph/uid :graph/name) (graph-access/mine store "bob"))))))
      (testing "twice changes nothing"
        (is (= graph (graph-access/add-group! store "ann" uid " dnd "))))
      (testing "counts each person once, whose groups are in it more than once"
        (provider-groups/remember! store "ann" ["dnd" "family"])
        (let [graph (graph-access/add-group! store "ann" uid "family")]
          (is (= ["dnd" "family"] (map :group/name (:graph/groups graph))))
          (is (= [:member ["dnd" "family"]] (entry graph "bob")))
          (is (= 2 (count (:graph/people graph))))
          (is (= 2 (count (graph-access/mine store "bob")))))))))


(deftest who-can-let-a-group-in
  (with-people
    (fn [store]
      (let [uid (:graph/uid (make! store "ann" "Hers"))
            add (fn [who group] (refused #(graph-access/add-group! store who uid group)))]
        (provider-groups/remember! store "ann" ["dnd"])
        (provider-groups/remember! store "bob" ["dnd"])
        (testing "an owner, for a group of their own"
          (is (= :not-in-group (add "ann" "Dnd")))
          (is (= :not-in-group (add "ann" "dn")))
          (is (= :not-found (add "bob" "dnd")))
          (is (= :not-found (add "root" "dnd")) "an admin does not let themselves in")
          (graph-access/add-person! store "ann" uid (email "bob"))
          (is (= :owner-required (add "bob" "dnd")))
          (is (nil? (add "ann" "dnd"))))
        (testing "an admin who owns it, for any group"
          (let [his (:graph/uid (make! store "root" "His"))]
            (is (= ["not seen yet"] (map :group/name (:graph/groups (graph-access/add-group! store "root" his "not seen yet")))))))
        (testing "with a name of 1 to 200 characters"
          (doseq [bad [nil "" "  " (apply str (repeat 201 "a"))]]
            (is (= :invalid-group-name (add "ann" bad)) (pr-str bad)))
          (is (= :not-in-group (add "ann" (apply str (repeat 200 "a"))))))))))


;; Those of a directory are in the contract of athens.features.provisioning.
(deftest choosing-a-group
  (with-people
    (fn [store]
      (is (= [] (graph-access/groups-to-choose store "root")) "without a directory there are none")
      (is (= :admin-required (refused #(graph-access/groups-to-choose store "ann")))))))


(deftest leaving-a-group
  (with-group
    (fn [store uid graph]
      (testing "takes the graph away at the next sign-in"
        (provider-groups/remember! store "bob" ["family"])
        (is (not (graph-access/in? store uid "bob")))
        (is (nil? (graph-access/agent-access store uid "bob")))
        (is (= ["first"] (map :graph/uid (graph-access/mine store "bob")))))
      (testing "or when the last one is too long ago"
        (provider-groups/remember! store "bob" ["dnd"])
        (is (graph-access/in? store uid "bob"))
        (helpers/pass-days! store 7.1)
        (is (not (graph-access/in? store uid "bob"))))
      (testing "never takes an owner away"
        (is (graph-access/in? store uid "ann")))
      (testing "leaves whoever was added by hand as well"
        (provider-groups/remember! store "bob" ["dnd"])
        (is (= [:member ["dnd"]] (entry (graph-access/add-person! store "ann" uid (email "bob")) "bob")))
        (is (= :in-graph (refused #(graph-access/add-person! store "ann" uid (email "bob")))))
        (provider-groups/remember! store "bob" [])
        (is (= [:member []] (entry (last (graph-access/mine store "ann")) "bob"))))
      (is (= 1 (count (:graph/groups graph)))))))


(deftest a-person-of-a-group
  (with-group
    (fn [store uid _]
      (testing "cannot be taken out, or leave, while the group is in"
        (is (= :in-group (refused #(graph-access/remove-person! store "ann" uid "bob"))))
        (is (= :in-group (refused #(graph-access/remove-person! store "bob" uid "bob"))))
        (is (graph-access/in? store uid "bob")))
      (testing "has no agents there until they say so, and keeps that when added by hand"
        (is (= :none (graph-access/agent-access store uid "bob")))
        (is (= :read (:graph/agent-access (graph-access/let-agents! store "bob" uid :read))))
        (is (= :write (:graph/agent-access (graph-access/let-agents! store "bob" uid :write))))
        (is (= :write (graph-access/agent-access store uid "bob")))
        (is (= :none (graph-access/agent-access store uid "ann")))
        (graph-access/add-person! store "ann" uid (email "bob"))
        (is (= :write (graph-access/agent-access store uid "bob"))))))
  (with-group
    (fn [store uid _]
      (testing "stays through the group alone when made a member"
        (is (= [:member ["dnd"]] (entry (graph-access/change-role! store "ann" uid "bob" :member) "bob")))
        (provider-groups/remember! store "bob" [])
        (is (not (graph-access/in? store uid "bob"))))
      (testing "is in the graph by hand from when they are made an owner"
        (provider-groups/remember! store "bob" ["dnd"])
        (is (= [:owner ["dnd"]] (entry (graph-access/change-role! store "ann" uid "bob" :owner) "bob")))
        (provider-groups/remember! store "bob" [])
        (is (= :owner (:graph/role (last (graph-access/mine store "bob")))))
        (is (nil? (refused #(graph-access/remove-person! store "ann" uid "bob"))))))))


(deftest taking-a-group-out
  (with-group
    (fn [store uid graph]
      (let [group   (:group/uid (first (:graph/groups graph)))
            other   (:graph/uid (make! store "ann" "Other"))
            _       (graph-access/add-group! store "ann" other "dnd")
            remove! (fn [who a-graph a-group] (refused #(graph-access/remove-group! store who a-graph a-group)))]
        (testing "is for an owner"
          (is (= :owner-required (remove! "bob" uid group)))
          (is (= :not-found (remove! "root" uid group))))
        (testing "is refused for a group that is not in this graph"
          (is (= :group-not-in-graph (remove! "ann" uid "dnd")))
          (is (= :group-not-in-graph (remove! "ann" other group))))
        (testing "ends it at once for who was in only through the group, in this graph"
          (let [left (graph-access/remove-group! store "ann" uid group)]
            (is (= [] (:graph/groups left)))
            (is (= ["ann"] (map :user/uid (:graph/people left)))))
          (is (not (graph-access/in? store uid "bob")))
          (is (graph-access/in? store other "bob")))
        (is (= :group-not-in-graph (remove! "ann" uid group)))))))


(deftest deleting-a-graph-with-a-group
  (with-group
    (fn [store uid _]
      (graph-access/let-agents! store "bob" uid :write)
      (jdbc/with-transaction [tx (:datasource store)]
                             (graph-access/delete! tx uid "ann"))
      (is (not (graph-access/in? store uid "bob")))
      (is (= [] (rows store "SELECT * FROM graph_groups")))
      (is (= [] (rows store "SELECT * FROM graph_group_agents"))))))


(deftest a-group-in-the-first-graph
  (with-people
    (fn [store]
      (graph-access/remove-person! store "root" "first" "bob")
      (provider-groups/remember! store "bob" ["dnd"])
      (graph-access/add-group! store "root" "first" "dnd")
      (testing "lets agents in from the start, as that graph always did"
        (is (= :write (graph-access/agent-access store "first" "bob")))))))


(deftest the-graphs-of-a-group
  (with-people
    (fn [store]
      (let [[one two gone] (map #(:graph/uid (make! store "root" %)) ["One" "Two" "Gone"])
            uids           #(set (map :graph/uid (graph-access/of-group store %)))]
        (provider-groups/remember! store "ann" ["dnd"])
        (doseq [[graph group] [[one "dnd"] [one "crew"] [two "dnd"] [gone "dnd"]]]
          (graph-access/add-group! store "root" graph group))
        (jdbc/with-transaction [tx (:datasource store)]
                               (graph-access/delete! tx gone "root"))
        (testing "are those that let it in and are not deleted, with everyone who is in them"
          (is (= #{one two} (uids "dnd")))
          (is (= #{} (uids "nobody")))
          (is (= [#{"root" "ann"}] (map #(set (map :user/uid (:graph/people %))) (graph-access/of-group store "crew")))))
        (testing "stay its graphs under another name"
          (jdbc/with-transaction [tx (:datasource store)]
                                 (is (nil? (graph-access/rename-group! tx "dnd" "crew"))))
          (is (= [#{} #{one two}] (map uids ["dnd" "crew"]))))))))
