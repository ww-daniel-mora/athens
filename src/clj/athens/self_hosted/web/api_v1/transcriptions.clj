(ns athens.self-hosted.web.api-v1.transcriptions
  "Turns a recording into text, with the speech service of the configuration. Athens
  keeps neither the recording nor the text: the caller puts the text where it belongs."
  (:require
    [athens.lib.ai-service.core            :as ai-service]
    [athens.lib.problem.core               :as problem]
    [athens.self-hosted.web.api-v1.ai-job  :as ai-job]
    [athens.self-hosted.web.api-v1.schema  :as v1-schema]
    [clojure.java.io                       :as io]
    [clojure.string                        :as string]
    [ring.middleware.multipart-params      :as multipart-params]))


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
  (let [{:keys [text]} (ai-service/ask-about-file! service "/audio/transcriptions" file (str "recording." ending) {:response_format "json"})]
    (when (string? text)
      (on-one-line text))))


(defn- handler
  [current-service]
  (let [places (ai-job/places 2)]
    (fn [{:keys [params]}]
      (let [service (current-service)
            {:keys [tempfile content-type]} (get params "file")
            ending (some-> content-type (string/split #";") first string/trim string/lower-case endings)]
        (try
          (cond
            (nil? service)
            (problem/not-found "This Athens has no speech service.")

            (nil? tempfile)
            (problem/validation-failed "No recording (expected the multipart field \"file\").")

            (nil? ending)
            (problem/problem 415 :unsupported-media-type (str "A recording has one of these types: " (string/join ", " (sort (keys endings))) "."))

            :else
            (ai-job/answer places "speech service" #(some->> (transcribe service tempfile ending) (hash-map :text))))
          (finally
            (some-> tempfile (io/delete-file true))))))))


(defn routes
  "`current-service` gives the speech service, or nil when there is none."
  [current-service]
  ["/transcriptions"
   {:of-account true
    :post {:openapi     {:operationId "transcribe"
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
           :handler     (handler current-service)}}])
