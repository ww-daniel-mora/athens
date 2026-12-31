(ns athens.lib.ai-service.core
  "Asks a service that runs a model, in the form of OpenAI's API. Many programs and
  outside services speak it.

  A question that gets no useful answer throws an exception. Its data has a `:type`,
  and the `:status` when there was one:

  - `:ai-service/unanswered`: the service is away, too slow or busy, or its answer
    cannot be read. The same question can work later.
  - `:ai-service/refused`: the service does not take this question, for example because
    of the key, the model or the length of a text. Asking again does not help.

  No exception holds the key, the address, or text from the question or the answer."
  (:require
    [clojure.data.json :as json]
    [clojure.string    :as string])
  (:import
    (clojure.lang
      ExceptionInfo)
    (java.io
      File)
    (java.net
      URI
      URISyntaxException)
    (java.net.http
      HttpClient
      HttpClient$Version
      HttpRequest
      HttpRequest$BodyPublisher
      HttpRequest$BodyPublishers
      HttpRequest$Builder
      HttpResponse
      HttpResponse$BodyHandlers)
    (java.time
      Duration)
    (java.util.concurrent
      ExecutionException
      TimeUnit
      TimeoutException)))


(def ^:private default-timeout-ms 30000)


(defn- bad-settings
  [message]
  (ex-info message {:type :ai-service/bad-settings}))


(defn- address
  [url]
  (let [uri (try (URI. url) (catch URISyntaxException _ nil))]
    (when-not (and uri
                   (#{"http" "https"} (some-> (.getScheme uri) string/lower-case))
                   (.getHost uri)
                   (or (= -1 (.getPort uri)) (< 0 (.getPort uri) 65536))
                   (not (or (.getUserInfo uri) (.getQuery uri) (.getFragment uri))))
      (throw (bad-settings "The address of an AI service has to be like http://host:8080/v1, and a host name has no _ in it")))
    (string/replace url #"/+$" "")))


(defn- secret
  "The key inside a function, so that nothing prints it with the service."
  [key]
  (when-some [key (some-> key string/trim not-empty)]
    ;; What Java says about an odd header has the header in it.
    (when-not (re-matches #"[\x21-\x7e]+" key)
      (throw (bad-settings "The key of an AI service has to be one line of ASCII without spaces")))
    (constantly key)))


(defn service
  "Returns the service with these settings, or nil when `:url` is empty. Sends nothing.
  Make it once and keep it, because it holds a thread.

  - `:url`: where the API starts, like `http://host:8080/v1`.
  - `:model`: the name of the model.
  - `:key`: for a service that asks for one.
  - `:timeout-ms`: how long an answer may take, 30 seconds when left out.

  Throws `:ai-service/bad-settings` for settings that cannot be used."
  [{:keys [url model key timeout-ms] :or {timeout-ms default-timeout-ms}}]
  (when-some [url (some-> url string/trim not-empty)]
    (when-not (and (string? model) (not (string/blank? model)))
      (throw (bad-settings "An AI service needs the name of a model")))
    (when-not (pos-int? timeout-ms)
      (throw (bad-settings "The time that an AI service may take has to be a whole number of milliseconds")))
    {:url        (address url)
     :model      model
     :secret     (secret key)
     :timeout-ms timeout-ms
     ;; Many of these services speak HTTP/1.1 only in the clear.
     :client     (-> (HttpClient/newBuilder)
                     (.version HttpClient$Version/HTTP_1_1)
                     (.connectTimeout (Duration/ofSeconds 5))
                     .build)}))


(defn- unanswered
  ([] (unanswered nil))
  ([status]
   (ex-info "The AI service did not answer" (cond-> {:type :ai-service/unanswered} status (assoc :status status)))))


(defn- send!
  [{:keys [^HttpClient client timeout-ms]} ^HttpRequest request]
  (let [answer (.sendAsync client request (HttpResponse$BodyHandlers/ofString))]
    (try
      ;; The limit is for the whole answer. That of a request can end with its first line.
      (.get answer timeout-ms TimeUnit/MILLISECONDS)
      (catch ExecutionException _
        (throw (unanswered)))
      (catch TimeoutException _
        (throw (unanswered)))
      (finally
        ;; Does nothing to an answer that is there.
        (.cancel answer true)))))


(defn- read-answer
  "The map in the text of an answer, or nil when the text is anything else."
  [text]
  (try
    (let [answer (json/read-str text :key-fn keyword :extra-data-fn json/on-extra-throw)]
      (when (map? answer) answer))
    (catch Exception _ nil)
    ;; Deep nesting.
    (catch StackOverflowError _ nil)))


(def ^:private busy
  "The statuses below 500 after which the same question can work later."
  #{408 425 429})


(defn- request-to
  "The start of a request to `path`, with the key when the service has one."
  ^HttpRequest$Builder [{:keys [url secret]} path]
  (cond-> ^HttpRequest$Builder (HttpRequest/newBuilder (URI/create (str url path)))
    secret (.header "Authorization" (str "Bearer " (secret)))))


(defn- answer
  "The answer to a request, a map with keywords as keys."
  [service ^HttpRequest$Builder request]
  (let [^HttpResponse response (send! service (.build request))
        status                 (.statusCode response)]
    (cond
      (= 200 status)
      (or (read-answer (.body response)) (throw (unanswered status)))

      (or (busy status) (<= 500 status))
      (throw (unanswered status))

      :else
      (throw (ex-info (str "The AI service refused a question (" status ")") {:type :ai-service/refused :status status})))))


(defn ask!
  "Sends `body`, a map with keywords as keys, to `path`, like `/embeddings`, and returns
  the answer, a map with keywords as keys. The model of the service is added to the body."
  [{:keys [model] :as service} path body]
  (answer service
          (-> (request-to service path)
              (.header "Content-Type" "application/json")
              (.POST (HttpRequest$BodyPublishers/ofString (json/write-str (assoc body :model model)))))))


(defn ask-about-file!
  "Sends a file to `path`, like `/audio/transcriptions`, and returns the answer, a map
  with keywords as keys. `file` is a `java.io.File`. The service sees it under
  `file-name`, and many tell the format from how that ends. `fields` is a map of
  keywords to texts that go with it. The model of the service is added to them."
  [{:keys [model] :as service} path ^File file file-name fields]
  (let [boundary (str (random-uuid))
        part     (fn [about text]
                   (str "--" boundary "\r\nContent-Disposition: form-data; " about "\r\n\r\n" text))
        start    (str (string/join (for [[field text] (assoc fields :model model)]
                                     (str (part (str "name=\"" (name field) "\"") text) "\r\n")))
                      (part (str "name=\"file\"; filename=\"" file-name "\"\r\nContent-Type: application/octet-stream") ""))]
    (answer service
            (-> (request-to service path)
                (.header "Content-Type" (str "multipart/form-data; boundary=" boundary))
                (.POST (HttpRequest$BodyPublishers/concat
                         (into-array HttpRequest$BodyPublisher
                                     [(HttpRequest$BodyPublishers/ofString start)
                                      (HttpRequest$BodyPublishers/ofFile (.toPath file))
                                      (HttpRequest$BodyPublishers/ofString (str "\r\n--" boundary "--\r\n"))])))))))


(def ^:private look-timeout-ms 3000)


(defn state
  "Tells within about three seconds how a service meets a small request. It asks for the
  list of models, so that no model has to work or to be loaded for it. Never throws for
  what the service does. Returns one of these:

  - `:answers`: the service is there. It may not have the model, or may not be able to
    do its work.
  - `:refuses-key`: the service is there, and does not take the key or the lack of one.
  - `:no-answer`: the service is away, too slow or broken.
  - `:off`: `service` is nil."
  [service]
  (if (nil? service)
    :off
    (try
      (let [quick  (update service :timeout-ms min look-timeout-ms)
            ^HttpResponse response (send! quick (.build (.GET (request-to service "/models"))))
            status (.statusCode response)]
        (cond
          (#{401 403} status) :refuses-key
          ;; Google says 400 for a wrong key.
          (and (= 400 status) (re-find #"(?i)api key" (.body response))) :refuses-key
          (<= 500 status)     :no-answer
          ;; Many servers of one model have no list and say 404.
          :else               :answers))
      (catch ExceptionInfo _ :no-answer))))
