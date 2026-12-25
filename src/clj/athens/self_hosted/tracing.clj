(ns athens.self-hosted.tracing
  "OpenTelemetry spans. Without the OpenTelemetry Java agent attached these do
  nothing.

  Traces leave the graph's own access control: whoever can open the tracing
  backend can read them. So a span carries what happened and how long it took,
  never what someone wrote. clj-otel's own with-span! and Ring middleware are
  not used because they record more than that: ex-data, which holds the
  rejected operation with its text, URL queries, which hold sign-in codes, and
  client addresses."
  (:require
    [steffan-westcott.clj-otel.api.trace.http :as trace-http]
    [steffan-westcott.clj-otel.api.trace.span :as span]
    [steffan-westcott.clj-otel.context        :as context])
  (:import
    (clojure.lang
      ExceptionInfo)))


(defn span*
  "Implementation of with-span."
  [span-opts f]
  (let [span-context (span/new-span! span-opts)]
    (try
      (context/with-context! span-context
                             (f))
      (catch Throwable ex
        (span/add-span-data! {:context    span-context
                              :status     {:code :error}
                              :attributes (cond-> {:error.type (.getName (class ex))}
                                            (and (instance? ExceptionInfo ex)
                                                 (keyword? (:type (ex-data ex))))
                                            (assoc :athens.error (str (:type (ex-data ex)))))})
        (throw ex))
      (finally
        (span/end-span! {:context span-context})))))


(defmacro with-span
  "Runs `body` in a span. `attributes` must never hold text from the graph,
  names, addresses or credentials."
  [span-name attributes & body]
  `(span* {:name ~span-name :attributes ~attributes}
          (fn [] ~@body)))


(defn wrap-server-span
  "Ring middleware: one span per HTTP request, named after its method. The
  API's router adds the route's template; the real path is not recorded, as it
  can hold a page title."
  [handler]
  (fn [{:keys [request-method uri headers] :as request}]
    (if (= "/health-check" uri)
      (handler request)
      (let [method (.toUpperCase (name request-method))]
        (span* {:name       method
                :span-kind  :server
                :parent     (context/headers->merged-context headers)
                :attributes {:http.request.method method}}
               (fn []
                 (let [response (handler request)
                       status   (:status response)]
                   (when (int? status)
                     (span/add-span-data! (cond-> {:attributes {:http.response.status_code status}}
                                            (<= 500 status) (assoc :status {:code :error}))))
                   response)))))))


(defn wrap-route
  "Reitit middleware: names the request's span after the matched route."
  [handler]
  (fn [request]
    (trace-http/add-route-data! (:request-method request)
                                (get-in request [:reitit.core/match :template]))
    (handler request)))
