(ns athens.self-hosted.fluree
  "Talks SPARQL to one ledger of a Fluree server.

  Each request throws `:fluree/refused` when Fluree says no, and `:fluree/unanswered`
  when there is no answer.
  After an `update!` without an answer the change may or may not be there: ask."
  (:require
    [clojure.data.json :as json]
    [clojure.string    :as string])
  (:import
    (java.io
      IOException)
    (java.net
      URI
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
      Duration)))


(def ^:private connect-timeout (Duration/ofSeconds 5))
(def ^:private answer-timeout (Duration/ofSeconds 30))


(defn- unanswered
  [status cause]
  (ex-info (str "Fluree did not answer" (when status (str " (" status ")")))
           (cond-> {:type :fluree/unanswered} status (assoc :status status))
           cause))


(defn- send!
  "Returns {:status :body}."
  [{:keys [^HttpClient client token]} ^HttpRequest$Builder request]
  (let [request                (cond-> request
                                 true  (.timeout answer-timeout)
                                 true  (.header "Accept" "application/sparql-results+json, application/json")
                                 token (.header "Authorization" (str "Bearer " token)))
        ^HttpResponse response (try
                                 (.send client (.build ^HttpRequest$Builder request) (HttpResponse$BodyHandlers/ofString))
                                 (catch IOException ex
                                   (throw (unanswered nil ex))))]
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
  "The body of an answer with an expected status. 502 and 504 come from something in
  between, and Fluree says 429 and 503 when it is busy: ask again later."
  [what expected {:keys [status body]}]
  (cond
    (expected status)             body
    (#{429 502 503 504} status) (throw (unanswered status nil))
    ;; The body can quote the request, which holds text of the graph.
    :else                         (throw (ex-info (str "Fluree refused to " what " (" status ")")
                                                  {:type :fluree/refused :status status}))))


(defn- one-line
  "The token without the line end that a file has. An odd one is refused here: what
  Java says about it has the token in it."
  [token]
  (when-some [token (some-> token string/trim not-empty)]
    (when-not (re-matches #"[\x21-\x7e]+" token)
      (throw (ex-info "The token for Fluree is not one line of plain letters" {:type :fluree/bad-token})))
    token))


(defn connect
  "The connection to `ledger` on the server at `url`. `token` is for a server that
  asks for one. Sends nothing."
  [{:keys [url token ledger]}]
  ;; Not shown, as an address can have a password in it.
  (when-not (re-find #"^https?://" (str url))
    (throw (ex-info "The address of Fluree has to start with http:// or https://" {:type :fluree/bad-address})))
  {:url    (string/replace url #"/+$" "")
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
  "Runs a SPARQL update: all of it, or none."
  [connection sparql]
  (check "update" #{200}
         (post! connection (str "/update?ledger=" (main-branch connection)) "application/sparql-update" sparql))
  nil)


(defn- value
  [{:strs [type value datatype]}]
  (cond
    (= type "uri")                                             (URI/create value)
    (= datatype "http://www.w3.org/2001/XMLSchema#integer") (parse-long value)
    (= datatype "http://www.w3.org/2001/XMLSchema#boolean") (parse-boolean value)
    :else                                                      value))


(defn select
  "The rows of a SPARQL SELECT: a map from the name of each variable, as a
  keyword, to its value: a URI, a string, a number or a boolean. Never throws
  `:fluree/refused`: a question that is refused says nothing about what is there."
  [connection sparql]
  (let [{:keys [status body]} (post! connection (str "/query/" (main-branch connection)) "application/sparql-query" sparql)
        answer                (if (= 200 status) body (throw (unanswered status nil)))]
    (mapv (fn [row]
            (into {} (map (fn [[variable binding]] [(keyword variable) (value binding)])) row))
          (get-in (json/read-str answer) ["results" "bindings"]))))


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
