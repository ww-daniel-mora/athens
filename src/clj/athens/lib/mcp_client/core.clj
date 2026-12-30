(ns athens.lib.mcp-client.core
  "Uses the tools of an MCP server, https://modelcontextprotocol.io, over HTTP. It is for a
  server that answers each request on its own, without a session.

  When the server is away, too slow, refuses the token or answers something else, a
  function throws an exception with the `:type` `:mcp-client/unanswered` in its data, and
  the `:status` when there was one. It never holds the token or a text."
  (:require
    [clojure.data.json :as json]
    [clojure.string    :as string])
  (:import
    (java.io
      IOException)
    (java.net
      URI)
    (java.net.http
      HttpClient
      HttpClient$Version
      HttpRequest
      HttpRequest$BodyPublishers
      HttpResponse
      HttpResponse$BodyHandlers)
    (java.time
      Duration)))


(def ^:private timeout (Duration/ofSeconds 30))


(defn server
  "Returns the MCP server at `url`, like `http://host:3020/mcp`, or nil for a blank one.
  Sends nothing. Make it once and keep it, because it holds a thread."
  [url]
  (when-some [url (some-> url string/trim not-empty)]
    {:url    url
     :client (-> (HttpClient/newBuilder)
                 (.version HttpClient$Version/HTTP_1_1)
                 (.connectTimeout (Duration/ofSeconds 5))
                 .build)}))


(defn- unanswered
  [status]
  (ex-info "The MCP server did not answer" (cond-> {:type :mcp-client/unanswered} status (assoc :status status))))


(defn- messages
  "The texts of the JSON in an answer, which is JSON or a stream of events with JSON."
  [^HttpResponse response]
  (let [body   (.body response)
        stream (string/starts-with? (-> response .headers (.firstValue "content-type") (.orElse "")) "text/event-stream")]
    (if stream
      (for [event (string/split body #"\r?\n\r?\n")]
        (->> (string/split-lines event)
             (keep #(second (re-matches #"data: ?(.*)" %)))
             (string/join "\n")))
      [body])))


(defn- read-map
  [text]
  (try
    (let [message (json/read-str text :key-fn keyword)]
      (when (map? message) message))
    (catch Exception _ nil)))


(defn- ask!
  "The result that the server gives for a request."
  [{:keys [^HttpClient client url]} token method params]
  (let [request  (-> (HttpRequest/newBuilder (URI/create url))
                     (.timeout timeout)
                     (.header "Authorization" (str "Bearer " token))
                     (.header "Content-Type" "application/json")
                     (.header "Accept" "application/json, text/event-stream")
                     (.header "MCP-Protocol-Version" "2025-06-18")
                     (.POST (HttpRequest$BodyPublishers/ofString
                              (json/write-str {:jsonrpc "2.0" :id 1 :method method :params params})))
                     .build)
        response (try
                   (.send client request (HttpResponse$BodyHandlers/ofString))
                   (catch IOException _ (throw (unanswered nil))))
        status   (.statusCode ^HttpResponse response)
        result   (when (= 200 status)
                   (some #(when (= 1 (:id %)) (:result %)) (keep read-map (messages response))))]
    (if (map? result)
      result
      (throw (unanswered status)))))


(defn tools
  "Returns the tools that the server has for whoever holds `token`, in its order. Each is a
  map with the `:name`, the `:description` and the `:inputSchema`, a JSON schema with
  keywords as keys. Reads the first page of the list only."
  [server token]
  (let [{:keys [tools]} (ask! server token "tools/list" {})]
    (if (sequential? tools)
      (mapv #(select-keys % [:name :description :inputSchema]) tools)
      (throw (unanswered 200)))))


(defn use!
  "Uses the tool `tool` with `arguments`, a map, and returns the texts of its answer as one
  `:text`. `:refused?` says whether the tool did not do it. Then the text says why."
  [server token tool arguments]
  (let [{:keys [content isError]} (ask! server token "tools/call" {:name tool :arguments arguments})]
    {:text     (string/join "\n" (keep :text (when (sequential? content) content)))
     :refused? (true? isError)}))
