(ns athens.self-hosted.web.api-v1.graphs
  "The graphs that someone is in, and making and changing one. What is in a graph has the
  same routes in each: see `athens.self-hosted.web.graph-address`."
  (:require
    [athens.self-hosted.secure-store          :as secure-store]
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
  (fn [{:keys [actor parameters]}]
    (let [position (juxt :graph/created-at :graph/uid)]
      (collection/answer (:query parameters)
                         {:list-name       "graphs"
                          :position        position
                          :position-schema [:tuple :string :string]
                          :fetch           (collection/sorted position (mapv shown (secure-store/graphs-of store (:user/uid actor))))}))))


(defn- answer
  "The response with the graph that `change` gives, or with why the store refused."
  [status change]
  (try
    {:status status :body (shown (change))}
    (catch ExceptionInfo ex
      (or (errors/from-secure-store-exception ex) (throw ex)))))


(defn routes
  "`ledger` is that of the first graph."
  [store ledger]
  ["/graphs"
   (merge actor/session-only {:tags ["Graphs"] :of-account true})
   [""
    {:get  {:openapi     {:operationId "listGraphs"}
            :summary     "The graphs that you are in, the oldest first"
            :parameters  {:query collection/query}
            :responses   {200 {:body (collection/of v1-schema/graph)}}
            :handler     (list-handler store)}
     :post {:openapi     {:operationId "createGraph"}
            :summary     "Make a graph"
            :description "Only you are in it. No token can use it."
            :parameters  {:body v1-schema/graph-create-body}
            :responses   {201 {:body v1-schema/graph}}
            :handler     (fn [{:keys [actor parameters]}]
                           (answer 201 #(secure-store/create-graph! store (:user/uid actor) ledger (:body parameters))))}}]
   ["/:uid"
    {:patch {:openapi     {:operationId "updateGraph"}
             :summary     "Change the name or the color of a graph. For an owner of it"
             :parameters  {:path v1-schema/uid-path :body v1-schema/graph-update-body}
             :responses   (merge {200 {:body v1-schema/graph}} (v1-schema/problems 404))
             :handler     (fn [{:keys [actor parameters]}]
                            (answer 200 #(secure-store/update-graph! store (:user/uid actor) (get-in parameters [:path :uid]) (:body parameters))))}}]])
