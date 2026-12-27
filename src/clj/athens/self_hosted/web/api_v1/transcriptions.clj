(ns athens.self-hosted.web.api-v1.transcriptions
  "Turns a recording into text, with the speech service of the configuration. Athens
  keeps neither the recording nor the text: the caller puts the text where it belongs."
  (:require
    [athens.lib.ai-service.core            :as ai-service]
    [athens.lib.problem.core               :as problem]
    [athens.self-hosted.web.api-v1.schema  :as v1-schema]
    [clojure.java.io                       :as io]
    [clojure.string                        :as string]
    [clojure.tools.logging                 :as log]
    [ring.middleware.multipart-params      :as multipart-params])
  (:import
    (clojure.lang
      ExceptionInfo)
    (java.util.concurrent
      Semaphore)))


(def ^:private at-once
  "How many recordings are with the service at a time. Each holds one of the few threads
  that answer requests, for minutes when the service is slow."
  2)


(def ^:private endings
  "The formats that browsers record in and speech services read, by the type of the file.
  A service tells the format from the end of the name."
  {"audio/webm"  "webm"
   "audio/ogg"   "ogg"
   "audio/mp4"   "mp4"
   "audio/mpeg"  "mp3"
   "audio/wav"   "wav"
   "audio/x-wav" "wav"})


(defn- on-one-line
  [text]
  (string/trim (string/replace text #"\s+" " ")))


(defn- transcribe
  [service file ending]
  (try
    (let [{:keys [text]} (ai-service/ask-about-file! service "/audio/transcriptions" file (str "recording." ending) {:response_format "json"})]
      (if (string? text)
        {:status 200 :body {:text (on-one-line text)}}
        (problem/problem 503 :unavailable "The answer of the speech service cannot be read.")))
    (catch ExceptionInfo ex
      (let [{:keys [type status]} (ex-data ex)]
        (case type
          :ai-service/unanswered
          (do (log/warn "The speech service did not answer. Status:" status)
              (problem/problem 503 :unavailable "The speech service did not answer. Send the recording again later."))

          :ai-service/refused
          (do (log/warn "The speech service refused a recording. Status:" status)
              (problem/problem 502 :refused "The speech service did not take the recording. The settings of the server may be wrong."))

          (throw ex))))))


(defn- handler
  [service]
  (let [places (Semaphore. at-once)]
    (fn [{:keys [params]}]
      (let [{:keys [tempfile content-type]} (get params "file")
            ending (some-> content-type (string/split #";") first string/trim string/lower-case endings)]
        (try
          (cond
            (nil? service)
            (problem/not-found "This Athens has no speech service.")

            (nil? tempfile)
            (problem/validation-failed "No recording (expected the multipart field \"file\").")

            (nil? ending)
            (problem/problem 415 :unsupported-media-type (str "A recording has one of these types: " (string/join ", " (sort (keys endings))) "."))

            (.tryAcquire places)
            (try
              (transcribe service tempfile ending)
              (finally (.release places)))

            :else
            (problem/problem 503 :unavailable "The speech service is busy with other recordings. Send this one again in a moment."))
          (finally
            (some-> tempfile (io/delete-file true))))))))


(defn routes
  "`service` is the speech service, or nil when there is none."
  [service]
  ["/transcriptions"
   {:post {:openapi     {:operationId "transcribe"
                         :requestBody {:required true
                                       :content  {"multipart/form-data"
                                                  {:schema {:type       "object"
                                                            :required   ["file"]
                                                            :properties {:file {:type "string" :format "binary"}}}}}}}
           :tags        ["Dictation"]
           :summary     "Turn a recording into text"
           :description "Athens keeps neither. Answers when all of the recording is done, which can take minutes. Whether there is a speech service is part of the session."
           :middleware  [multipart-params/wrap-multipart-params]
           :responses   (merge {200 {:body v1-schema/transcription}} (v1-schema/problems 404 415 502 503))
           :handler     (handler service)}}])
