(ns athens.self-hosted.web.api-v1.answers-test
  (:require
    [athens.common-db                             :as common-db]
    [athens.common-events                         :as common-events]
    [athens.common-events.graph.atomic            :as atomic-ops]
    [athens.common-events.resolver.atomic         :as resolver]
    [athens.features.api-tokens.core              :as api-tokens]
    [athens.self-hosted.op-log-test-helpers       :as op-log-helpers]
    [athens.self-hosted.secure-store-test-helpers :as helpers]
    [athens.self-hosted.web.api-v1                :as api-v1]
    [clojure.data.json                            :as json]
    [clojure.string                               :as string]
    [clojure.test                                 :refer [deftest is testing]]
    [datascript.core                              :as d]
    [next.jdbc                                    :as jdbc]
    [org.httpkit.server                           :as http]))


(defn- serve
  [respond]
  (http/run-server (fn [request] (respond (update request :body #(json/read-str (slurp %) :key-fn keyword))))
                   {:port 0 :legacy-return-value? false :ip "127.0.0.1"}))


(defn- url
  [server path]
  (str "http://127.0.0.1:" (http/server-port server) path))


(defn- json-answer
  [body]
  {:status 200 :headers {"content-type" "application/json"} :body (json/write-str body)})


(defn- saying
  [text]
  (constantly (json-answer {:choices [{:message {:role "assistant" :content text}}]})))


(defn- tool
  "An MCP server that finds and reads one block. `used` gets each call, with the token."
  [used]
  (fn [{:keys [headers] {:keys [method params]} :body}]
    (swap! used conj (assoc params :token (some-> (get headers "authorization") (subs 7))))
    (json-answer {:id 1 :result (if (= "tools/list" method)
                                  {:tools [{:name "read" :description "Reads" :inputSchema {:type "object" :properties {:page {}}}}]}
                                  {:content [{:type "text" :text "- [gate] Tomas fixed it"}]})})))


(defn- with-api
  "Calls `(f ask store)` with an API whose language model gives `(model request)`, and whose
  MCP server gives `(mcp request)`. `ask` sends a question and returns the response."
  [{:keys [model mcp settings] :or {model (saying "Tomas [1].") mcp (tool (atom []))}} f]
  (helpers/with-store
    (fn [store]
      (helpers/insert-account! store {:uid "ann" :email "ann@example.com" :display-name "Ann"})
      (let [servers (mapv serve [model mcp])
            conn    (common-db/create-conn)
            config  {:config {:in-memory?     true
                              :language-model (merge {:url (url (first servers) "/v1") :model "writer" :ask? true :mcp-url (url (second servers) "/mcp")}
                                                     settings)}}]
        (doseq [op [(atomic-ops/make-page-new-op "Garden")
                    (atomic-ops/make-block-new-op "gate" {:page/title "Garden" :relation :first})
                    (atomic-ops/make-block-save-op "gate" "Tomas fixed it")]]
          (d/reset-conn! conn (:db (resolver/apply-event @conn (common-events/build-atomic-event op)))))
        (let [handler (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) config nil store nil)]
          (try
            (f (fn [body & {:keys [headers session] :or {session {:user/uid "ann"}}}]
                 (handler {:request-method :post
                           :uri            "/api/v1/answers"
                           :headers        (or headers {})
                           :session        session
                           :body-params    body}))
               store)
            (finally (run! #(deref (http/server-stop! %)) servers))))))))


(defn- detail
  [response]
  [(:status response) (get-in response [:body :detail])])


(deftest a-question
  (testing "gets the answer of the model, with its name and the blocks that it is from"
    (with-api {}
      (fn [ask _]
        (let [{:keys [status body]} (ask {:question "Who fixed the gate?"})]
          (is (= 200 status))
          (is (= "Tomas [1]." (:text body)))
          (is (= "writer" (:model body)))
          (is (= [["gate" "Tomas fixed it" "Garden"]] (map (juxt :uid :string (comp :title :page)) (:blocks body))))))))

  (testing "is looked up as an agent of whoever asks, in this graph, with a token that ends"
    (let [used (atom [])]
      (with-api {:mcp (tool used)}
        (fn [ask store]
          (ask {:question "Who fixed the gate?"})
          (is (= #{"first"} (into #{} (map (comp :graph :arguments)) @used)))
          (is (some #{"Who fixed the gate?"} (map (comp :like :arguments) @used)))
          (is (string/starts-with? (:token (first @used)) "athens_pat_"))
          (is (nil? (api-tokens/account-of store (:token (first @used)))))))))

  (testing "tells the model what the graph is called"
    (let [asked (atom nil)
          model (fn [request] (reset! asked (-> request :body :messages last :content)) ((saying "a") request))]
      (with-api {:model model}
        (fn [ask _]
          (ask {:question "Who?"})
          (is (string/includes? @asked "The graph is called \"Athens\"."))))))

  (testing "says which day it is, for whoever asks when they tell"
    (let [asked (atom nil)
          model (fn [request] (reset! asked (-> request :body :messages first :content)) ((saying "a") request))]
      (with-api {:model model}
        (fn [ask _]
          (ask {:question "Who?" :today "June 30, 2026"})
          (is (string/includes? @asked "Today is June 30, 2026."))
          (ask {:question "Who?"})
          (is (re-find #"Today is [A-Z][a-z]+ \d\d, \d{4}\." @asked))))))

  (testing "with an answer before makes the model look further with the tools"
    (let [asked (atom nil)
          model (fn [request] (reset! asked (:body request)) ((saying "Tomas [1].") request))]
      (with-api {:model model}
        (fn [ask _]
          (is (= 200 (:status (ask {:question "Who?" :before {:text "Someone." :blocks []}}))))
          (is (= ["read"] (map (comp :name :function) (:tools @asked))))
          (is (some #{"Someone."} (map :content (:messages @asked)))))))))


(deftest a-newer-question
  (let [reading (promise)
        go-on   (promise)
        model   (fn [{:keys [body] :as request}]
                  (when (string/includes? (:content (last (:messages body))) "Question: first")
                    (deliver reading true)
                    (deref go-on 10000 nil))
                  ((saying "Tomas [1].") request))]
    (with-api {:model model}
      (fn [ask store]
        (helpers/insert-account! store {:uid "bob" :email "bob@example.com" :display-name "Bob"})
        (testing "stops the one before of the same person at once, and not that of someone else"
          (let [first-one (future (ask {:question "first"}))]
            (is (true? (deref reading 5000 false)))
            (ask {:question "second"} :session {:user/uid "bob"})
            (is (= :waits (deref first-one 200 :waits)))
            (is (= 200 (:status (ask {:question "second"}))))
            (is (= [409 "You asked something else after this."] (detail (deref first-one 2000 nil))))))
        (testing "that comes after an answer finds nothing to stop"
          (is (= [200 200] (repeatedly 2 #(:status (ask {:question "second"}))))))
        (deliver go-on true)))))


(deftest no-answer
  (testing "without an account, or with a token"
    (with-api {}
      (fn [ask store]
        (is (= 401 (:status (ask {:question "Who?"} :session nil))))
        (let [{:token/keys [value]} (api-tokens/make! store "ann" {:access :write})]
          (is (= 403 (:status (ask {:question "Who?"} :headers {"authorization" (str "Bearer " value)}))))))))

  (testing "in a graph that is closed to agents, and nothing goes to the model"
    (let [used (atom [])]
      (with-api {:mcp (tool used) :model (fn [_] (swap! used conj :model) {:status 500})}
        (fn [ask store]
          (jdbc/execute! (:datasource store) ["UPDATE graph_members SET agent_access = 'none'"])
          (is (= [403 "This graph is closed to agents. You can open it in its settings."] (detail (ask {:question "Who?"}))))
          (is (= [] @used))))))

  (testing "without a model, the switch or an MCP server"
    (doseq [settings [{:url ""} {:ask? false} {:mcp-url " "}]]
      (with-api {:settings settings} (fn [ask _] (is (= 404 (:status (ask {:question "Who?"}))) settings)))))

  (testing "for no question or a very long one"
    (with-api {}
      (fn [ask _]
        (is (= [400 400 400 200] (map #(:status (ask {:question %})) ["" " " (apply str (repeat 1001 "a")) (apply str (repeat 1000 "a"))]))))))

  (testing "when the model or the MCP server is away, and the answer says which"
    (with-api {:model (constantly {:status 500})}
      (fn [ask _] (is (= [503 "The language model did not answer. Try again later."] (detail (ask {:question "Who?"}))))))
    (with-api {:mcp (constantly {:status 401})}
      (fn [ask _] (is (= [503 "Athens could not look into your notes. Try again later."] (detail (ask {:question "Who?"}))))))))
