(ns athens.self-hosted.web.api-v1.ai-job
  "A request that waits for an AI service."
  (:require
    [athens.lib.ai-service.core :as ai-service]
    [athens.lib.problem.core :as problem]
    [clojure.string          :as string]
    [clojure.tools.logging   :as log])
  (:import
    (clojure.lang
      ExceptionInfo)
    (java.util.concurrent
      Semaphore)))


(defn places
  "Room for `at-once` jobs at a time. Each holds one of the few threads that answer
  requests, for minutes when the service is slow."
  [at-once]
  (Semaphore. at-once))


(defn- text-or-problem
  [service-name ask]
  (try
    (if-let [text (ask)]
      {:status 200 :body {:text text}}
      (problem/problem 503 :unavailable (str "The answer of the " service-name " cannot be read.")))
    (catch ExceptionInfo ex
      (let [{:keys [type status]} (ex-data ex)]
        (case type
          :ai-service/unanswered
          (do (log/warn (str "The " service-name " did not answer. Status:") status)
              (problem/problem 503 :unavailable (str "The " service-name " did not answer. Try again later.")))

          :ai-service/refused
          (do (log/warn (str "The " service-name " refused a request. Status:") status)
              (problem/problem 502 :refused (str "The " service-name " refused. The settings of the server may be wrong.")))

          (throw ex))))))


(defn answer
  "The response with the text that `(ask)` returns, nil when it finds none in what the
  service said. `service-name` is what to call the service, like \"speech service\"."
  [^Semaphore places service-name ask]
  (if (.tryAcquire places)
    (try
      (text-or-problem service-name ask)
      (finally (.release places)))
    (problem/problem 503 :unavailable (str (string/capitalize (str "the " service-name)) " is busy. Try again in a moment."))))


(defn say!
  "What the language model `service` says about `note` when it is told `task`, or nil when
  it says nothing or breaks off."
  [service task note]
  (let [answer  (ai-service/ask! service "/chat/completions"
                                 {:messages [{:role "system" :content task}
                                             {:role "user" :content (str "<note>\n" note "\n</note>")}]})
        choices (:choices answer)
        {:keys [finish_reason message]} (when (sequential? choices) (first choices))
        content (:content message)]
    (when (and (string? content) (not= "length" finish_reason))
      (-> content
          ;; Some models think aloud first.
          (string/replace #"(?s)^\s*<think>.*?</think>" "")
          string/trim
          not-empty))))
