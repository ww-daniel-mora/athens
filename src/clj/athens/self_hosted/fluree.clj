(ns athens.self-hosted.fluree
  "Talks SPARQL to one ledger of a Fluree server.

  Every function throws when Fluree refuses a request or does not answer. After
  an `update!` without an answer the change may or may not be there: ask."
  (:require
    [clojure.data.json :as json]
    [clojure.string    :as string])
  (:import
    (java.net
      URI
      URLEncoder)
    (java.net.http
      HttpClient
      HttpClient$Version
      HttpRequest
      HttpRequest$BodyPublishers
      HttpResponse
      HttpResponse$BodyHandlers)
    (java.nio.charset
      StandardCharsets)
    (java.time
      Duration)))


(def ^:private connect-timeout (Duration/ofSeconds 5))
(def ^:private answer-timeout (Duration/ofSeconds 30))


(defn- post!
  "Returns {:status :body}."
  [{:keys [^HttpClient client url token]} path content-type ^String body]
  (let [request                (cond-> (HttpRequest/newBuilder (URI/create (str url "/v1/fluree" path)))
                                 true  (.timeout answer-timeout)
                                 true  (.header "Content-Type" content-type)
                                 true  (.header "Accept" "application/sparql-results+json, application/json")
                                 token (.header "Authorization" (str "Bearer " token))
                                 true  (.POST (HttpRequest$BodyPublishers/ofString body)))
        ^HttpResponse response (.send client (.build request) (HttpResponse$BodyHandlers/ofString))]
    {:status (.statusCode response) :body (.body response)}))


(defn- check
  "The body of an answer with an expected status."
  [what expected {:keys [status body]}]
  (if (expected status)
    body
    ;; The body can quote the request, which holds text of the graph.
    (throw (ex-info (str "Fluree refused to " what " (" status ")")
                    {:type :fluree/refused :status status}))))


(defn connect!
  "A connection to `ledger` on the server at `url`, which is made when it is not
  there. `token` is for a server that asks for one."
  [{:keys [url token ledger]}]
  (let [connection {:url    url
                    :token  token
                    :ledger (str ledger ":main")
                    ;; Fluree speaks HTTP/1.1 only in the clear.
                    :client (-> (HttpClient/newBuilder)
                                (.version HttpClient$Version/HTTP_1_1)
                                (.connectTimeout connect-timeout)
                                .build)}]
    (check "make the ledger" #{201 409}
           (post! connection "/create" "application/json" (json/write-str {:ledger ledger})))
    connection))


(defn update!
  "Runs a SPARQL update: all of it, or none."
  [{:keys [ledger] :as connection} sparql]
  (check "update" #{200}
         (post! connection (str "/update?ledger=" (URLEncoder/encode ^String ledger StandardCharsets/UTF_8))
                "application/sparql-update" sparql))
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
  keyword, to its value: a URI, a string, a number or a boolean."
  [{:keys [ledger] :as connection} sparql]
  (let [answer (check "answer" #{200}
                      (post! connection (str "/query/" ledger) "application/sparql-query" sparql))]
    (mapv (fn [row]
            (into {} (map (fn [[variable binding]] [(keyword variable) (value binding)])) row))
          (get-in (json/read-str answer) ["results" "bindings"]))))


(defn literal
  "The string `s` as SPARQL writes it."
  [s]
  (let [escaped (string/escape s {\\ "\\\\", \" "\\\"", \newline "\\n", \return "\\r", \tab "\\t",
                                  \backspace "\\b", \formfeed "\\f"})]
    (str \" escaped \")))
