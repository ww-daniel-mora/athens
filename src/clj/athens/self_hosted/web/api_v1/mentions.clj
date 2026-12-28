(ns athens.self-hosted.web.api-v1.mentions
  "Which pages a text mentions, so that a caller can offer links to them."
  (:require
    [athens.lib.problem.core              :as problem]
    [athens.self-hosted.graph-api         :as graph-api]
    [athens.self-hosted.web.api-v1.ai-job :as ai-job]
    [athens.self-hosted.web.api-v1.schema :as v1-schema])
  (:import
    (java.util.concurrent
      Semaphore)))


(defn routes
  [api]
  (let [^Semaphore places (ai-job/places 2)]
    ["/mentions"
     {:post {:openapi     {:operationId "findMentions"}
             :tags        ["Links"]
             :summary     "Find the pages that a text mentions"
             :description "For a text without links. Changes nothing in the graph. Pages that the text names in other words are found only when Athens can search by meaning, and the first answer after a start can take long then."
             :parameters  {:body v1-schema/mentions-body}
             :responses   (merge {200 {:body v1-schema/mentions}} (v1-schema/problems 503))
             :handler     (fn [{{{:keys [text]} :body} :parameters}]
                            (if (.tryAcquire places)
                              (try
                                {:status 200
                                 :body   {:mentions (mapv #(-> % (assoc :sure (:sure? %)) (dissoc :sure?))
                                                          (graph-api/find-mentions api text))}}
                                (finally (.release places)))
                              (problem/problem 503 :unavailable "Athens is looking for pages in other texts. Try again in a moment.")))}}]))
