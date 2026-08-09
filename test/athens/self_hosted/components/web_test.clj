(ns athens.self-hosted.components.web-test
  "Proves the metrics-listener split (see components/web.clj's own
  docstrings) against REAL http-kit sockets, not just handler logic -
  matching auth_surface_test.clj's own 'a check that looks right in a
  docstring but isn't actually wired' discipline. Specifically: no
  listener at all (connection-refused, not merely a 404) on the metrics
  port when disabled; the main :http port never serves /metrics either
  way; the metrics port serves it when enabled; the optional Bearer
  token actually gates it."
  (:require
    [athens.common-db                  :as common-db]
    [athens.self-hosted.components.web :as web]
    [athens.self-hosted.secure-store-test-helpers :as helpers]
    [clojure.test                      :as t :refer [deftest is testing]]
    [com.stuartsierra.component        :as component]
    [iapetos.collector.jvm             :as jvm]
    [iapetos.collector.ring            :as iapetos.ring]
    [iapetos.core                      :as prometheus])
  (:import
    (java.net ConnectException Socket URI)
    (java.net.http HttpClient HttpRequest HttpResponse$BodyHandlers)
    (java.time Duration)))


(def ^:dynamic *secure-store* nil)


(defn- with-secure-store
  [test-fn]
  (helpers/with-store
    (fn [store]
      (binding [*secure-store* store]
        (test-fn)))))


(t/use-fixtures :each with-secure-store)


(defn- test-registry
  []
  (-> (prometheus/collector-registry)
      jvm/initialize
      iapetos.ring/initialize))


(defn- test-webserver
  "A real, fully-wired WebServer component - the same record production
  boots, component/start/stop called directly rather than via a full
  system (fluree/oidc are safe as nil/{} at construction time, same as
  auth_surface_test.clj's own test-handler already relies on for
  make-handler)."
  [metrics-config http-port]
  (component/start
    (web/map->WebServer
      {:config     {:config {:in-memory? true
                             :http       {:port http-port}
                             :metrics    metrics-config}}
       :datascript {:conn (common-db/create-conn)}
       :fluree     nil
       :metrics    {:registry (test-registry)}
       :oidc       {}
       :secure-store *secure-store*})))


(def ^:private http-client (HttpClient/newHttpClient))


(defn- get-request
  [port path & [headers]]
  (let [builder  (-> (HttpRequest/newBuilder)
                     (.uri (URI. (str "http://localhost:" port path)))
                     (.timeout (Duration/ofSeconds 2)))
        _        (doseq [[k v] headers] (.header builder ^String k ^String v))
        request  (-> builder .GET .build)
        response (.send http-client request (HttpResponse$BodyHandlers/ofString))]
    {:status (.statusCode response) :body (.body response)}))


(defn- connection-refused?
  [port]
  (try
    (.close (Socket. "localhost" ^int port))
    false
    (catch ConnectException _ true)))


(deftest metrics-listener-off-by-default
  (testing "no listener at all on the metrics port when :metrics :enabled? is false -
            connection-refused, not just an unauthenticated 404 on an open port - and
            the main :http port never serves /metrics either"
    (let [server (test-webserver {:enabled? false :port 18091 :token nil} 18090)]
      (try
        (is (nil? (:metrics-httpkit server)))
        (is (connection-refused? 18091))
        (is (= 404 (:status (get-request 18090 "/metrics"))))
        (finally (component/stop server))))))


(deftest metrics-listener-enabled-no-token
  (testing "serves the registry on its own port with no token configured; the main
            :http port still never serves it"
    (let [server (test-webserver {:enabled? true :port 18092 :token nil} 18190)]
      (try
        (is (some? (:metrics-httpkit server)))
        (let [result (get-request 18092 "/metrics")]
          (is (= 200 (:status result)))
          (is (re-find #"http_requests_total" (:body result))))
        (is (= 404 (:status (get-request 18190 "/metrics"))))
        (finally (component/stop server))))))


(deftest metrics-listener-token-gated
  (testing "401s with no/wrong Authorization, 200s with the right Bearer token"
    (let [server (test-webserver {:enabled? true :port 18093 :token "s3cr3t-token"} 18290)]
      (try
        (is (= 401 (:status (get-request 18093 "/metrics"))))
        (is (= 401 (:status (get-request 18093 "/metrics" {"Authorization" "Bearer wrong-token"}))))
        (is (= 200 (:status (get-request 18093 "/metrics" {"Authorization" "Bearer s3cr3t-token"}))))
        (finally (component/stop server))))))


(deftest metrics-handler-path-and-method-behavior
  (testing "make-metrics-handler in isolation - non-/metrics paths and non-GET methods,
            no real socket needed"
    (let [handler (web/make-metrics-handler (test-registry) nil)]
      (is (= 404 (:status (handler {:request-method :get :uri "/" :headers {}}))))
      (is (= 405 (:status (handler {:request-method :post :uri "/metrics" :headers {}})))))))
