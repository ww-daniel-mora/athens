(ns athens.self-hosted.web.api-v1.connected-agents
  "The AI agents that use Athens for the caller, under /api/v1."
  (:require
    [athens.features.connected-agents.core    :as connected-agents]
    [athens.self-hosted.web.api-v1.actor      :as actor]
    [athens.self-hosted.web.api-v1.collection :as collection]
    [athens.self-hosted.web.api-v1.schema     :as v1-schema]))


(defn- list-handler
  [store]
  (fn [{:keys [actor parameters]}]
    (let [position (juxt :agent/last-used-at :agent/client)]
      (collection/answer (:query parameters)
                         {:list-name       ["agents" (:user/uid actor)]
                          :position        position
                          :position-schema [:tuple :string :string]
                          :fetch           (collection/sorted position
                                                              (connected-agents/mine store (:user/uid actor))
                                                              collection/newest-first)}))))


(defn routes
  [store]
  ["/agents"
   (merge actor/session-only actor/of-account {:tags ["Signing in"]})
   [""
    {:get {:openapi     {:operationId "listAgents"}
           :summary     "The agents that use Athens for you, the latest first"
           :description "Those that your sign-in provider let in, and that used Athens in the last 30 days. A program with a token is in the list of tokens."
           :parameters  {:query collection/query}
           :responses   {200 {:body (collection/of v1-schema/connected-agent)}}
           :handler     (list-handler store)}}]])
