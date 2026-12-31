(ns athens.self-hosted.web.api-v1.suggested-pages
  "What a text mentions that could be a page of its own, found by the language model of the
  configuration."
  (:require
    [athens.lib.language-model.core       :as language-model]
    [athens.lib.problem.core              :as problem]
    [athens.self-hosted.graph-api         :as graph-api]
    [athens.self-hosted.web.api-v1.ai-job :as ai-job]
    [athens.self-hosted.web.api-v1.schema :as v1-schema]
    [clojure.data.json                    :as json]))


(def ^:private task
  (str "You help a person keep a personal wiki. The note is one that the person dictated. Name what in "
       "it deserves a page of its own: something the person is likely to write about again, or to look "
       "up. That is a person with a full name, an organization, a project, a book or other work, a place "
       "to go to, a method, a tool, a medical or technical term, or an idea with a name.\n"
       "Do not name everyday things and people without a full name (milk, mom, a movie), tasks, dates, "
       "feelings, or general words (work, meeting, problem, idea). Most short notes have nothing. Then "
       "the list is empty. Name five at most, the most specific first.\n"
       "Copy each name exactly as the note has it, letter for letter, without \"the\" or \"a\" before it. Do "
       "not translate.\n"
       "Answer with JSON only. For \"Talked to Ada Lovelace about double-entry bookkeeping, then bought "
       "milk.\" that is {\"pages\": [\"Ada Lovelace\", \"double-entry bookkeeping\"]}, and for \"Bought milk, "
       "that went well.\" it is {\"pages\": []}."))


(defn- names
  "The names in what the model says, or nil when it does not say them as asked. Some models
  put words or a fence around it."
  [said]
  (let [pages (try
                (some-> (re-find #"(?s)\{.*\}" said) (json/read-str :key-fn keyword) :pages)
                (catch Exception _ nil))]
    (when (sequential? pages)
      (filterv string? pages))))


(defn routes
  "`current-service` gives the language model, or nil when there is none."
  [api current-service]
  (let [places (ai-job/places 2)]
    ["/suggested-pages"
     {:post {:openapi     {:operationId "suggestPages"}
             :tags        ["Links"]
             :summary     "Find what in a text could be a new page"
             :description "Changes nothing in the graph. What is the name of a page already is left out: `POST /mentions` finds that. Whether there is a language model for this is part of the session."
             :parameters  {:body v1-schema/mentions-body}
             :responses   (merge {200 {:body v1-schema/suggested-pages}} (v1-schema/problems 404 502 503))
             :handler     (fn [{{{:keys [text]} :body} :parameters}]
                            (if-some [service (current-service)]
                              (let [response (ai-job/answer places "language model" #(when-some [names (some-> (language-model/work-on! service task text) names)] {:names names}))]
                                (cond-> response
                                  (= 200 (:status response))
                                  (assoc :body {:pages (graph-api/find-new-pages api text (get-in response [:body :names]))})))
                              (problem/not-found "This Athens has no language model that suggests pages.")))}}]))
