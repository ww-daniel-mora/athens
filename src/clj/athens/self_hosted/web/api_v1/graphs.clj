(ns athens.self-hosted.web.api-v1.graphs
  "The graphs that someone is in, making, changing and deleting one, and who is in it. What is in a
  graph has the same routes in each: see `athens.self-hosted.web.graph-address`."
  (:require
    [athens.features.graph-access.core        :as graph-access]
    [athens.features.membership.core          :as membership]
    [athens.features.provider-groups.core     :as provider-groups]
    [athens.self-hosted.clients               :as clients]
    [athens.self-hosted.directory             :as directory]
    [athens.self-hosted.web.api-v1.actor      :as actor]
    [athens.self-hosted.web.api-v1.collection :as collection]
    [athens.self-hosted.web.api-v1.schema     :as v1-schema]
    [athens.self-hosted.web.errors            :as errors]
    [athens.self-hosted.web.graph-address     :as graph-address])
  (:import
    (clojure.lang
      ExceptionInfo)))


(defn- shown
  [{:graph/keys [uid] :as graph}]
  (assoc graph :graph/address (graph-address/address uid)))


(defn- list-handler
  [store]
  (fn [{:keys [actor access parameters]}]
    (let [position (juxt :graph/created-at :graph/uid)
          graphs   (cond->> (graph-access/mine store (:user/uid actor))
                     access (remove (comp #{:none} :graph/agent-access)))]
      (collection/answer (:query parameters)
                         {:list-name       "graphs"
                          :position        position
                          :position-schema [:tuple :string :string]
                          :fetch           (collection/sorted position (mapv shown graphs))}))))


(defn- or-refused
  "The response that `respond` gives, or the one with why the store refused."
  [respond]
  (try
    (respond)
    (catch ExceptionInfo ex
      (or (errors/from-refusal ex) (throw ex)))))


(defn- answer
  "The response with the graph that `change` gives, or with why the store refused."
  [status change]
  (or-refused (fn [] {:status status :body (shown (change))})))


(defn- add-person-handler
  [store]
  (fn [{:keys [actor] {{:keys [uid]} :path {:keys [email]} :body} :parameters}]
    (or-refused
      (fn []
        (let [graph (graph-access/add-person! store (:user/uid actor) uid email)]
          (directory/show! uid (graph-access/people store uid (:user/uid actor)))
          {:status 201 :body (shown graph)})))))


(defn- remove-person-handler
  [store]
  (fn [{:keys [actor] {{:keys [uid user]} :path} :parameters}]
    (or-refused
      (fn []
        (let [left (graph-access/remove-person! store (:user/uid actor) uid user)]
          ;; An open connection would go on receiving every edit.
          (clients/disconnect-user! user uid)
          (directory/show! uid left)
          {:status 204})))))


(defn- delete-handler
  [store erase-deleted!]
  (fn [{:keys [actor] {{:keys [uid]} :path} :parameters}]
    (or-refused
      (fn []
        (membership/delete-graph! store (:user/uid actor) uid)
        ;; Whoever has it open would see it until they do something.
        (clients/disconnect-graph! uid)
        (erase-deleted!)
        {:status 204}))))


(defn- my-groups-handler
  [store]
  (fn [{:keys [actor parameters]}]
    (collection/answer (:query parameters)
                       {:list-name       "groups"
                        :position        :group/name
                        :position-schema :string
                        :fetch           (collection/sorted :group/name (mapv (partial hash-map :group/name)
                                                                              (provider-groups/of store (:user/uid actor))))})))


(defn- change-groups-handler
  "`change!` gets the store, the uid of who asks, and the parameters, and returns the graph."
  [store status change!]
  (fn [{:keys [actor parameters]}]
    (or-refused
      (fn []
        (let [uid    (get-in parameters [:path :uid])
              mine   (graph-access/mine store (:user/uid actor))
              before (:graph/people (some #(when (= uid (:graph/uid %)) %) mine))
              graph  (change! store (:user/uid actor) parameters)]
          (directory/moved! uid before (:graph/people graph))
          {:status status :body (shown graph)})))))


(defn routes
  "`ledger` is that of the first graph. `erase-deleted!` deletes the content of the graphs
  that are deleted, and does not throw."
  [store ledger erase-deleted!]
  [""
   ["/groups"
    {:get (merge actor/session-only
                 {:tags        ["Graphs"]
                  :of-account  true
                  :openapi     {:operationId "listMyGroups" :security [{:session []}]}
                  :summary     "The groups of single sign-on that you are in, by name"
                  :description "As the provider said when you last signed in, for seven days. None when this Athens does not use groups."
                  :parameters  {:query collection/query}
                  :responses   (merge {200 {:body (collection/of v1-schema/group)}} (v1-schema/problems 403))
                  :handler     (my-groups-handler store)})}]
   ["/graphs"
    (merge actor/session-only {:tags ["Graphs"] :of-account true})
    [""
     {:get  {:access      :read
             :openapi     {:operationId "listGraphs"}
             :summary     "The graphs that you are in, the oldest first"
             :description "With a token: those of them that you let agents use."
             :parameters  {:query collection/query}
             :responses   {200 {:body (collection/of v1-schema/graph)}}
             :handler     (list-handler store)}
      :post {:openapi     {:operationId "createGraph"}
             :summary     "Make a graph"
             :description "Only you are in it. No token can use it until you allow that."
             :parameters  {:body v1-schema/graph-create-body}
             :responses   {201 {:body v1-schema/graph}}
             :handler     (fn [{:keys [actor parameters]}]
                            (answer 201 #(graph-access/make! store (:user/uid actor) ledger (:body parameters))))}}]
    ["/:uid"
     {:patch  {:openapi     {:operationId "updateGraph"}
               :summary     "Change the name or the color of a graph. For an owner of it"
               :parameters  {:path v1-schema/uid-path :body v1-schema/graph-update-body}
               :responses   (merge {200 {:body v1-schema/graph}} (v1-schema/problems 404))
               :handler     (fn [{:keys [actor parameters]}]
                              (answer 200 #(graph-access/change! store (:user/uid actor) (get-in parameters [:path :uid]) (:body parameters))))}
      :delete {:openapi     {:operationId "deleteGraph"}
               :summary     "Delete a graph for good. For an owner of it"
               :description "Everyone loses it at once, with its pages, its history and its uploaded files, and nobody can bring it back. Invites to it stop working. The first graph of a server cannot be deleted."
               :parameters  {:path v1-schema/uid-path}
               :responses   (merge {204 {}} (v1-schema/problems 404 409))
               :handler     (delete-handler store erase-deleted!)}}]
    ["/:uid/agents"
     {:put {:openapi     {:operationId "letAgentsUseGraph"}
            :summary     "Say what your agents may do in a graph"
            :description "It is about every token of yours, and about nobody else's. A token that can only read does not write here either."
            :parameters  {:path v1-schema/uid-path :body v1-schema/agent-access-body}
            :responses   (merge {200 {:body v1-schema/graph}} (v1-schema/problems 404))
            :handler     (fn [{:keys [actor parameters]}]
                           (answer 200 #(graph-access/let-agents! store (:user/uid actor) (get-in parameters [:path :uid])
                                                                  (get-in parameters [:body :access]))))}}]
    ["/:uid/groups"
     {:post {:openapi     {:operationId "addGroupToGraph"}
             :summary     "Let a group of single sign-on use a graph. For an owner of it"
             :description "Everyone in the group can then read and change everything in the graph, for as long as they are in the group. You must be in the group yourself, or be an admin. Athens knows who is in a group from when each person last signed in, for seven days."
             :parameters  {:path v1-schema/uid-path :body v1-schema/graph-group-body}
             :responses   (merge {201 {:body v1-schema/graph}} (v1-schema/problems 403 404))
             :handler     (change-groups-handler store 201 #(graph-access/add-group! %1 %2 (get-in %3 [:path :uid]) (get-in %3 [:body :name])))}}]
    ["/:uid/groups/:group"
     {:delete {:openapi     {:operationId "removeGroupFromGraph"}
               :summary     "End that a group can use a graph. For an owner of it"
               :description "Whoever is in the graph only through this group is out at once, also where they have it open."
               :parameters  {:path v1-schema/graph-group-path}
               :responses   (merge {200 {:body v1-schema/graph}} (v1-schema/problems 404 409))
               :handler     (change-groups-handler store 200 #(graph-access/remove-group! %1 %2 (get-in %3 [:path :uid]) (get-in %3 [:path :group])))}}]
    ["/:uid/people"
     {:post {:openapi     {:operationId "addPersonToGraph"}
             :summary     "Add someone who has an account to a graph. For an owner of it"
             :description "They can read and change everything in it, and see its history. For someone without an account, an admin makes an invite with this graph."
             :parameters  {:path v1-schema/uid-path :body v1-schema/graph-person-body}
             :responses   (merge {201 {:body v1-schema/graph}} (v1-schema/problems 404 409))
             :handler     (add-person-handler store)}}]
    ["/:uid/people/:user"
     {:parameters {:path v1-schema/graph-person-path}}
     [""
      {:patch  {:openapi     {:operationId "changeRoleInGraph"}
                :summary     "Make someone in a graph an owner or a member. For an owner of it"
                :parameters  {:body v1-schema/graph-role-body}
                :responses   (merge {200 {:body v1-schema/graph}} (v1-schema/problems 404 409))
                :handler     (fn [{:keys [actor parameters]}]
                               (let [{:keys [uid user]} (:path parameters)]
                                 (answer 200 #(graph-access/change-role! store (:user/uid actor) uid user (get-in parameters [:body :role])))))}
       :delete {:openapi     {:operationId "removePersonFromGraph"}
                :summary     "Take someone out of a graph"
                :description "For an owner of it. Everyone can take themselves out. It works at once, also where they have the graph open. What they wrote stays. The last owner cannot go."
                :responses   (merge {204 {}} (v1-schema/problems 404 409))
                :handler     (remove-person-handler store)}}]]]])
