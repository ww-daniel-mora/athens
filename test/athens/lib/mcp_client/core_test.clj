(ns athens.lib.mcp-client.core-test
  (:require
    [athens.lib.mcp-client.core :as mcp-client]
    [clojure.data.json          :as json]
    [clojure.string             :as string]
    [clojure.test               :refer [deftest is testing]]
    [org.httpkit.server         :as http]))


(defn- with-server
  "What `(f server)` returns, for a server that gives `(respond request)`. The body of the
  request is read."
  [respond f]
  (let [server (http/run-server (fn [request] (respond (update request :body #(json/read-str (slurp %) :key-fn keyword))))
                                {:port 0 :legacy-return-value? false :ip "127.0.0.1"})]
    (try
      (f (mcp-client/server (str " http://127.0.0.1:" (http/server-port server) "/mcp ")))
      (finally @(http/server-stop! server)))))


(defn- result
  [result]
  {:status 200 :headers {"content-type" "application/json"} :body (json/write-str {:jsonrpc "2.0" :id 1 :result result})})


(def ^:private text-answer {:content [{:type "text" :text "One"} {:type "image" :data "x"} {:type "text" :text "Two"}]})


(deftest a-server
  (testing "is nil without an address"
    (is (nil? (mcp-client/server nil)))
    (is (nil? (mcp-client/server " ")))))


(deftest the-tools
  (testing "are listed in the order of the server, with what each takes"
    (let [asked (atom nil)
          tools [{:name "read" :description "Reads" :inputSchema {:type "object" :properties {:page {:type "string"}}}}
                 {:name "find" :description "Finds" :inputSchema {:type "object"}}]]
      (is (= tools (with-server (fn [request]
                                  (reset! asked request)
                                  (result {:tools (map #(assoc % :annotations {:readOnlyHint true}) tools)}))
                     #(mcp-client/tools % "secret"))))
      (testing "for whoever holds the token"
        (is (= ["/mcp" "Bearer secret" "tools/list"]
               ((juxt :uri #(get-in % [:headers "authorization"]) (comp :method :body)) @asked)))))))


(deftest using-a-tool
  (testing "gives its texts as one"
    (let [asked (atom nil)]
      (is (= {:text "One\nTwo" :refused? false}
             (with-server (fn [request] (reset! asked (:body request)) (result text-answer))
               #(mcp-client/use! % "secret" "read" {:page "Bees" :limit 5}))))
      (is (= ["tools/call" {:name "read" :arguments {:page "Bees" :limit 5}}] ((juxt :method :params) @asked)))))

  (testing "says when the tool did not do it"
    (is (= {:text "No page." :refused? true}
           (with-server (constantly (result {:content [{:type "text" :text "No page."}] :isError true}))
             #(mcp-client/use! % "secret" "read" {})))))

  (testing "reads an answer that comes as events"
    (is (= {:text "One\nTwo" :refused? false}
           (with-server (constantly {:status  200
                                     :headers {"content-type" "text/event-stream; charset=utf-8"}
                                     :body    (str "event: message\ndata: {\"jsonrpc\":\"2.0\",\"method\":\"notifications/progress\"}\n\n"
                                                   "event: message\ndata: " (:body (result text-answer)) "\n\n")})
             #(mcp-client/use! % "secret" "read" {}))))))


(deftest a-server-that-does-not-answer
  (doseq [[response status] [[{:status 401 :body "secret"} 401] [{:status 500} 500] [{:status 200 :body "<html>"} 200]
                             [{:status 200 :body "[1]"} 200] [{:status 200 :body "{\"id\":1,\"error\":{\"message\":\"secret\"}}"} 200]]
          ask               [#(mcp-client/tools % "secret") #(mcp-client/use! % "secret" "read" {:page "private"})]]
    (let [ex (try (with-server (constantly response) ask) nil (catch Exception ex ex))]
      (testing "makes both throw, with the status"
        (is (= {:type :mcp-client/unanswered :status status} (ex-data ex)) response))
      (testing "and without the token or a text"
        (is (not (re-find #"secret|private" (pr-str ex)))))))
  (testing "makes both throw when nobody is there"
    (doseq [ask [#(mcp-client/tools % "secret") #(mcp-client/use! % "secret" "read" {})]]
      (is (= {:type :mcp-client/unanswered}
             (try (ask (mcp-client/server "http://127.0.0.1:1/mcp")) nil (catch Exception ex (ex-data ex))))))))


(deftest a-list-of-tools-that-is-none
  (testing "counts as no answer"
    (is (string/includes? (try (with-server (constantly (result {:tools "read"})) #(mcp-client/tools % "secret")) ""
                               (catch Exception ex (ex-message ex)))
                          "did not answer"))))
