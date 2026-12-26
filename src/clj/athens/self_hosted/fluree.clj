(ns athens.self-hosted.fluree
  "Talks SPARQL to one ledger of a Fluree server.

  Each request throws `:fluree/unanswered` when it did not get what it asked for.
  After an `update!` without an answer the change may or may not be there: ask."
  (:require
    [clojure.data.json :as json]
    [clojure.string    :as string])
  (:import
    (java.net
      URI
      URISyntaxException
      URLEncoder)
    (java.net.http
      HttpClient
      HttpClient$Version
      HttpRequest
      HttpRequest$BodyPublishers
      HttpRequest$Builder
      HttpResponse
      HttpResponse$BodyHandlers)
    (java.nio.charset
      StandardCharsets)
    (java.time
      Duration)
    (java.util.concurrent
      ExecutionException
      TimeUnit
      TimeoutException)))


(def ^:private connect-timeout (Duration/ofSeconds 5))
(def ^:private answer-timeout (Duration/ofSeconds 30))


(defn- unanswered
  [message cause]
  (ex-info message {:type :fluree/unanswered} cause))


(defn- send!
  "Returns {:status :body}. `answer-timeout` is for the whole answer: that of a
  request ends with the first line of it on some versions of Java."
  [{:keys [^HttpClient client token]} ^HttpRequest$Builder request]
  (let [request                (cond-> request
                                 true  (.header "Accept" "application/sparql-results+json, application/json")
                                 token (.header "Authorization" (str "Bearer " token)))
        answer                 (.sendAsync client (.build ^HttpRequest$Builder request) (HttpResponse$BodyHandlers/ofString))
        ^HttpResponse response (try
                                 (.get answer (.toMillis ^Duration answer-timeout) TimeUnit/MILLISECONDS)
                                 (catch ExecutionException ex
                                   (throw (unanswered "Fluree did not answer" (ex-cause ex))))
                                 (catch TimeoutException ex
                                   (.cancel answer true)
                                   (throw (unanswered "Fluree did not answer" ex))))]
    {:status (.statusCode response) :body (.body response)}))


(defn- request
  ^HttpRequest$Builder [{:keys [url]} path]
  (HttpRequest/newBuilder (URI/create (str url "/v1/fluree" path))))


(defn- post!
  [connection path content-type ^String body]
  (send! connection (doto (request connection path)
                      (.header "Content-Type" content-type)
                      (.POST (HttpRequest$BodyPublishers/ofString body)))))


(defn- check
  "The body of an answer with an expected status. No other status says anything about
  what was asked: a disk that is full is a \"bad request\" to Fluree."
  [what expected {:keys [status body]}]
  (if (expected status)
    body
    ;; Not the body: it can quote the request, which holds text of the graph.
    (throw (unanswered (str "Fluree could not " what " (" status ")") nil))))


(defn- one-line
  "The token without the line end that a file has. An odd one is refused here: what
  Java says about it has the token in it."
  [token]
  (when-some [token (some-> token string/trim not-empty)]
    (when-not (re-matches #"[\x21-\x7e]+" token)
      (throw (ex-info "The token for Fluree is not one line of plain letters" {:type :fluree/bad-token})))
    token))


(defn- base-address
  "The address without a slash at its end. An odd one is refused here, and not
  shown: it can have a password in it."
  [url]
  (let [uri (try (URI. (str url)) (catch URISyntaxException _ nil))]
    (when-not (and uri (#{"http" "https"} (.getScheme uri)) (.getHost uri))
      (throw (ex-info "The address of Fluree has to be like http://host:8090" {:type :fluree/bad-address})))
    (string/replace url #"/+$" "")))


(defn connect
  "The connection to `ledger` on the server at `url`. `token` is for a server that
  asks for one. Sends nothing."
  [{:keys [url token ledger]}]
  {:url    (base-address url)
   :token  (one-line token)
   :ledger ledger
   ;; Fluree speaks HTTP/1.1 only in the clear.
   :client (-> (HttpClient/newBuilder)
               (.version HttpClient$Version/HTTP_1_1)
               (.connectTimeout connect-timeout)
               .build)})


(defn- main-branch
  "The ledger as a part of an address."
  [{:keys [ledger]}]
  (string/replace (URLEncoder/encode (str ledger ":main") StandardCharsets/UTF_8) "+" "%20"))


(defn ledger?
  "Whether the ledger is there."
  [connection]
  (get (json/read-str (check "look for the ledger" #{200}
                             (send! connection (request connection (str "/exists/" (main-branch connection))))))
       "exists"))


(defn create-ledger!
  "Makes the ledger, unless it is there."
  [{:keys [ledger] :as connection}]
  (check "make the ledger" #{201 409}
         (post! connection "/create" "application/json" (json/write-str {:ledger ledger})))
  nil)


(defn drop-ledger!
  "Deletes the ledger with everything in it."
  [{:keys [ledger] :as connection}]
  (check "delete the ledger" #{200}
         (post! connection "/drop" "application/json" (json/write-str {:ledger ledger :hard true})))
  nil)


(defn update!
  "Runs a SPARQL update: all of it, or none. Throws `:fluree/too-large` when Fluree
  will never take it."
  [connection sparql]
  (let [answer (post! connection (str "/update?ledger=" (main-branch connection)) "application/sparql-update" sparql)]
    (when (= 413 (:status answer))
      (throw (ex-info "This change is too large" {:type :fluree/too-large})))
    (check "save this" #{200} answer))
  nil)


(defn- value
  [{:strs [type value datatype]}]
  (cond
    (= type "uri")                                             (URI/create value)
    (= datatype "http://www.w3.org/2001/XMLSchema#integer") (parse-long value)
    (= datatype "http://www.w3.org/2001/XMLSchema#boolean") (parse-boolean value)
    :else                                                      value))


(defn as-of
  "The part of a SELECT, before its pattern, that asks the ledger as it was after its
  transaction number `t`."
  [{:keys [ledger]} t]
  (str " FROM <" (string/replace (URLEncoder/encode ledger StandardCharsets/UTF_8) "+" "%20") ":main@t:" t "> "))


(defn select
  "The rows of a SPARQL SELECT: a map from the name of each variable, as a
  keyword, to its value: a URI, a string, a number or a boolean."
  [connection sparql]
  (let [answer (check "look this up" #{200}
                      (post! connection (str "/query/" (main-branch connection)) "application/sparql-query" sparql))
        rows   (try
                 (get-in (json/read-str answer) ["results" "bindings"])
                 (catch Exception ex
                   (throw (unanswered "Fluree's answer cannot be read" ex))))]
    (mapv (fn [row]
            (into {} (map (fn [[variable binding]] [(keyword variable) (value binding)])) row))
          rows)))


(defn literal
  "The string `s` as SPARQL writes it. Throws when half of a character is in it,
  which no text file can hold."
  [s]
  (when (re-find #"[\ud800-\udfff]" s)
    (throw (ex-info "This text has half of a character in it" {:type :fluree/not-text})))
  ;; SPARQL reads \uXXXX everywhere, before it reads strings: a backslash that is
  ;; written as two would still join a "u0027" after it. \u005C is a backslash.
  (let [escaped (string/escape s {\\ "\\u005C\\u005C", \" "\\\"", \newline "\\n", \return "\\r", \tab "\\t",
                                  \backspace "\\b", \formfeed "\\f"})]
    (str \" escaped \")))
