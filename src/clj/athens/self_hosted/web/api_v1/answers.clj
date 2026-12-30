(ns athens.self-hosted.web.api-v1.answers
  "Answers to questions about the graph, by the language model of the configuration. It
  reads as an agent of whoever asks: through the MCP server, and only in a graph that this
  person opened to agents."
  (:require
    [athens.features.api-tokens.core      :as api-tokens]
    [athens.features.ask.core             :as ask]
    [athens.features.graph-access.core    :as graph-access]
    [athens.lib.language-model.core       :as language-model]
    [athens.lib.mcp-client.core           :as mcp-client]
    [athens.lib.problem.core              :as problem]
    [athens.self-hosted.graph-api         :as graph-api]
    [athens.self-hosted.web.api-v1.ai-job :as ai-job]
    [athens.self-hosted.web.api-v1.schema :as v1-schema]
    [clojure.string                       :as string])
  (:import
    (java.net
      URI)
    (java.time
      LocalDate
      ZoneOffset)
    (java.time.format
      DateTimeFormatter)
    (java.util
      Locale)))


(defn service
  "What the browser may know about who answers, or nil when nobody does. `settings` is
  `:language-model` of the configuration."
  [{:keys [url model ask? mcp-url]}]
  (when (and ask? (not-any? string/blank? [url mcp-url]))
    {:model model
     :host  (.getHost (URI. (string/trim url)))}))


(defn- day-in-utc
  "The day it is, as the title of its page has it."
  []
  (.format (LocalDate/now ZoneOffset/UTC) (DateTimeFormatter/ofPattern "MMMM dd, yyyy" Locale/US)))


(defn- sources
  [api graph language-model mcp-server token]
  {:look-up  (fn [tool arguments]
               (let [{:keys [text refused?]} (mcp-client/use! mcp-server token tool (assoc arguments :graph graph))]
                 (when-not refused? text)))
   :tools    #(mcp-client/tools mcp-server token)
   :reply    (partial language-model/reply! language-model)
   :pages-in #(graph-api/pages-named api %)
   :block    (fn [uid]
               (when-some [{:block/keys [string page]} (graph-api/read-block api uid)]
                 {:string string :page (:page/title page)}))})


(defn- answer
  [api graph language-model mcp-server store user-uid {:keys [question before today]}]
  (api-tokens/lend
    store user-uid
    (fn [token]
      (let [sources (sources api graph language-model mcp-server token)
            today   (or today (day-in-utc))]
        (some-> (if before
                  (ask/look-further! sources question before today)
                  (ask/answer! sources question today))
                (update :blocks (partial mapv #(graph-api/read-block api %))))))))


(defn routes
  "`language-model` and `mcp-server` are nil in an Athens that answers no questions. `graph`
  is the uid of the graph."
  [api store graph language-model mcp-server]
  (let [places (ai-job/places 3)]
    ["/answers"
     {:post {:openapi     {:operationId "answer"}
             :tags        ["Writing"]
             :summary     "Answer a question about the graph"
             :description "A language model answers from the blocks that fit. Changes nothing in the graph. The model gets the question and those blocks, so this needs a graph that you opened to agents. Whether there is a model for this is part of the session."
             :parameters  {:body v1-schema/question}
             :responses   (merge {200 {:body v1-schema/answer}} (v1-schema/problems 403 404 502 503))
             :handler     (fn [{:keys [actor] {:keys [body]} :parameters}]
                            (cond
                              (not (and language-model mcp-server))
                              (problem/not-found "This Athens answers no questions.")

                              (= :none (graph-access/agent-access store graph (:user/uid actor)))
                              (problem/forbidden "This graph is closed to agents. You can open it in its settings.")

                              :else
                              (ai-job/answer places "language model"
                                             #(answer api graph language-model mcp-server store (:user/uid actor) body))))}}]))
