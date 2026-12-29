(ns athens.self-hosted.tracing-test
  "Traces are read outside the graph's access control, so nothing a person
  wrote, and no credential or address, may reach a span."
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events.graph.atomic    :as atomic-graph-ops]
    [athens.self-hosted.components.web    :as web]
    [athens.self-hosted.op-log-test-helpers :as op-log-helpers]
    [athens.self-hosted.secure-store-test-helpers :as helpers]
    [athens.self-hosted.tracing           :as tracing]
    [athens.self-hosted.web.datascript    :as web.datascript]
    [clojure.string                       :as str]
    [clojure.test                         :refer [deftest is testing use-fixtures]]
    [iapetos.collector.ring               :as iapetos.ring]
    [iapetos.core                         :as prometheus]
    [steffan-westcott.clj-otel.api.otel   :as otel])
  (:import
    (io.opentelemetry.sdk
      OpenTelemetrySdk)
    (io.opentelemetry.sdk.testing.exporter
      InMemorySpanExporter)
    (io.opentelemetry.sdk.trace
      SdkTracerProvider)
    (io.opentelemetry.sdk.trace.data
      SpanData)
    (io.opentelemetry.sdk.trace.export
      SimpleSpanProcessor)))


(def ^:private secret "zq-secret-text")


(defonce ^:private exporter
  (let [in-memory (InMemorySpanExporter/create)
        provider  (-> (SdkTracerProvider/builder)
                      (.addSpanProcessor (SimpleSpanProcessor/create in-memory))
                      .build)]
    (otel/set-default-otel! (-> (OpenTelemetrySdk/builder)
                                (.setTracerProvider provider)
                                .build))
    in-memory))


(use-fixtures :each (fn [f] (.reset ^InMemorySpanExporter exporter) (f)))


(defn- spans
  []
  (vec (.getFinishedSpanItems ^InMemorySpanExporter exporter)))


(defn- named
  [span-name]
  (first (filter #(= span-name (.getName ^SpanData %)) (spans))))


(defn- attributes
  [^SpanData span]
  (into {} (map (fn [[k v]] [(str k) v])) (.asMap (.getAttributes span))))


(deftest failed-span-records-only-the-kind-of-error
  (is (thrown? Exception
        (tracing/with-span "work" {}
                           (throw (ex-info (str "message " secret) {:type :some/problem :text secret})))))
  (let [span (named "work")]
    (is (= "ERROR" (str (.getStatusCode (.getStatus ^SpanData span)))))
    (is (= ":some/problem" (get (attributes span) "athens.error")))
    (is (= "clojure.lang.ExceptionInfo" (get (attributes span) "error.type")))
    (is (not (str/includes? (str (spans)) secret)))))


(deftest edits-are-traced-without-their-text
  (let [conn   (common-db/create-conn)
        op-log (op-log-helpers/new-op-log)
        exec!  #(web.datascript/exec! {:conn conn} op-log {:config {:in-memory? true}}
                                      {:event/id (random-uuid) :event/type :op/atomic :event/op %})]
    (testing "accepted"
      (is (= :accepted (:event/status (exec! (atomic-graph-ops/make-page-new-op secret)))))
      (is (= ":page/new" (get (attributes (named "resolve op")) "athens.op.type"))))
    (testing "rejected"
      (is (= :rejected (:event/status (exec! (atomic-graph-ops/make-block-save-op secret secret))))))
    (is (= ["resolve op" "append to log" "resolve op"] (map #(.getName ^SpanData %) (spans))))
    (is (not (str/includes? (str (spans)) secret)))))


(deftest requests-are-named-by-route-without-query-path-or-address
  (helpers/with-store
    (fn [store]
      (let [handler (web/make-handler {:graphs       {:first-graph {:datascript {:conn (common-db/create-conn)}
                                                                    :op-log     (op-log-helpers/new-op-log)}}
                                       :config       {:config {:in-memory? true}}
                                       :metrics      {:registry (iapetos.ring/initialize (prometheus/collector-registry))}
                                       :secure-store store})
            request (fn [uri]
                      (handler {:request-method :get :uri uri :query-string (str "code=" secret)
                                :scheme :http :server-name "localhost" :server-port 80
                                :remote-addr "203.0.113.9"
                                :headers {"user-agent" secret "cookie" secret "x-forwarded-for" "203.0.113.9"}}))]
        (is (= 401 (:status (request "/api/v1/whoami"))))
        (request (str "/" secret))
        (request "/health-check")
        (testing "the route's template names the span"
          (is (= {"http.request.method" "GET" "http.route" "/api/v1/whoami" "http.response.status_code" 401}
                 (select-keys (attributes (named "GET /api/v1/whoami"))
                              ["http.request.method" "http.route" "http.response.status_code"]))))
        (testing "an unknown path is named by method alone, and health checks are left out"
          (is (= ["GET /api/v1/whoami" "GET"] (map #(.getName ^SpanData %) (spans)))))
        (is (not (str/includes? (str (spans)) secret)))
        (is (not (str/includes? (str (spans)) "203.0.113.9")))))))
