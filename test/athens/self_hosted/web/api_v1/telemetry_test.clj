(ns athens.self-hosted.web.api-v1.telemetry-test
  "Mirrors assets_test.clj's in-process ring-handler style: the bare
  api-v1/make-handler, not the full components.web/make-handler - the
  latter's wrap-session middleware resolves :session from a real cookie,
  overwriting (not reading through) whatever's set directly on a raw test
  request map, which is why assets_test.clj's own session-based tests
  also stay at this layer. :body-params is injected directly rather than
  raw JSON bytes for the same reason: the global muuntaja wrap-format
  that would normally populate it from a real body lives one layer up, in
  components/web.clj, not here - reitit's request coercion reads
  :body-params/:query-params/:path-params regardless of what put them
  there, so this still genuinely exercises the malli schema. The log-line
  assertion rebinds clojure.tools.logging/*logger-factory* to a spy
  implementing impl/LoggerFactory + impl/Logger - the standard way to
  assert on tools.logging output without touching stdout/logback at all."
  (:require
    [athens.common-db                                :as common-db]
    [athens.common.telemetry-limits                  :as limits]
    [athens.self-hosted.components.invitation-mailer :as mailer]
    [athens.self-hosted.op-log-test-helpers :as op-log-helpers]
    [athens.self-hosted.secure-store-test-helpers    :as helpers]
    [athens.self-hosted.web.api-v1                   :as api-v1]
    [athens.self-hosted.web.api-v1.schema            :as schema]
    [clojure.test                                     :as t :refer [deftest is testing]]
    [clojure.tools.logging                           :as log]
    [clojure.tools.logging.impl                       :as log.impl]
    [malli.core                                       :as m]))


(def ^:dynamic *secure-store* nil)


(defn- with-secure-store
  [test-fn]
  (helpers/with-store
    (fn [store]
      (binding [*secure-store* store]
        (test-fn)))))


(t/use-fixtures :each with-secure-store)


(defn- disabled-mailer
  []
  (reify mailer/InvitationMailer
    (enabled? [_] false)

    (invitation-url [_ raw-token] (str "https://athens.example.com/#/invite/" raw-token))

    (send-invitation-email! [_ _ _] (throw (ex-info "unexpected send in a disabled-mailer test" {})))))


(defn- active-user!
  [uid]
  (helpers/insert-account! *secure-store*
                           {:uid uid :email (str uid "@example.com")
                            :display-name "Someone"}))


(defn- test-handler
  [conn]
  (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) {:config {:in-memory? true}} nil
                       *secure-store* (disabled-mailer)))


(defn- telemetry-request
  [{:keys [session token]} body]
  (cond-> {:request-method :post
           :uri            "/api/v1/telemetry"
           :headers        (cond-> {}
                             token (assoc "authorization" (str "Bearer " token)))
           :body-params    body}
    session (assoc :session session)))


(def valid-body
  {:entries [{:level "error" :message "boom" :route "/page/abc"
              :app-version "2.1.0-beta.24" :client-time "2026-08-22T00:00:00Z"
              :breadcrumbs ["debug one" "debug two"]}]})


(deftest unauthenticated-request-is-rejected
  (testing "no session, no Bearer token - rejected before any log line is produced"
    (let [conn    (common-db/create-conn)
          handler (test-handler conn)
          logged  (atom [])
          spy-logger  (reify log.impl/Logger
                        (enabled? [_ _] true)

                        (write! [_ level throwable message] (swap! logged conj [level throwable message])))
          spy-factory (reify log.impl/LoggerFactory
                        (name [_] "spy")

                        (get-logger [_ _] spy-logger))]
      (binding [log/*logger-factory* spy-factory]
        (let [result (handler (telemetry-request {} valid-body))]
          (is (= 401 (:status result)))
          (is (empty? @logged) "an unauthenticated request must never produce a log line"))))))


(deftest valid-request-is-accepted-and-logged
  (testing "a real actor's entries are accepted and forwarded through
            tools.logging under the athens.client logger name"
    (let [conn    (common-db/create-conn)
          handler (test-handler conn)
          logged  (atom [])
          spy-logger  (reify log.impl/Logger
                        (enabled? [_ _] true)

                        (write! [_ level throwable message] (swap! logged conj [level throwable message])))
          spy-factory (reify log.impl/LoggerFactory
                        (name [_] "spy")

                        (get-logger [_ logger-ns] (is (= "athens.client" logger-ns)) spy-logger))]
      (active-user! "telemetry-uid")
      (binding [log/*logger-factory* spy-factory]
        (let [result (handler (telemetry-request {:session {:user/uid "telemetry-uid"}} valid-body))]
          (is (= 200 (:status result)))
          (is (= {:ok true :accepted 1} (:body result)))
          (is (= 1 (count @logged)))
          (let [[level throwable message] (first @logged)]
            (is (= :error level))
            (is (nil? throwable))
            (is (re-find #"actor=telemetry-uid" message))
            (is (re-find #"message=boom" message))
            (is (re-find #"debug one" message) "breadcrumbs are included")))))))


(deftest event-id-is-included-when-present-and-omitted-gracefully-when-absent
  (testing "event-id is the first, most grep-friendly token in the formatted
            line when the client sent one - see docs/adr/0007 - and its
            absence (e.g. a raw window.onerror capture with no in-flight
            op) doesn't break formatting"
    (let [conn    (common-db/create-conn)
          handler (test-handler conn)
          logged  (atom [])
          spy-logger  (reify log.impl/Logger
                        (enabled? [_ _] true)

                        (write! [_ level throwable message] (swap! logged conj [level throwable message])))
          spy-factory (reify log.impl/LoggerFactory
                        (name [_] "spy")

                        (get-logger [_ _] spy-logger))]
      (active-user! "telemetry-uid")
      (binding [log/*logger-factory* spy-factory]
        (let [with-id    (assoc-in valid-body [:entries 0 :event-id] "abc-123")
              result     (handler (telemetry-request {:session {:user/uid "telemetry-uid"}} with-id))
              [_ _ msg]  (first @logged)]
          (is (= 200 (:status result)))
          (is (re-find #"^event-id=abc-123 actor=telemetry-uid" msg))))
      (reset! logged [])
      (binding [log/*logger-factory* spy-factory]
        (let [result    (handler (telemetry-request {:session {:user/uid "telemetry-uid"}} valid-body))
              [_ _ msg] (first @logged)]
          (is (= 200 (:status result)))
          (is (re-find #"^event-id= actor=telemetry-uid" msg)
              "no event-id in the request body - formats as blank, not nil/an exception"))))))


(deftest oversized-payload-is-rejected
  (testing "malli coercion rejects a message beyond the configured bound -
            the actual protection against an unbounded payload, since this
            codebase has no global body-size middleware"
    (let [conn    (common-db/create-conn)
          handler (test-handler conn)]
      (active-user! "telemetry-uid")
      (let [oversized (assoc-in valid-body [:entries 0 :message] (apply str (repeat 3000 "x")))
            result    (handler (telemetry-request {:session {:user/uid "telemetry-uid"}} oversized))]
        (is (= 400 (:status result)))))))


(deftest too-many-entries-in-one-request-is-rejected
  (testing "more than 20 entries in one batch is rejected outright"
    (let [conn    (common-db/create-conn)
          handler (test-handler conn)]
      (active-user! "telemetry-uid")
      (let [too-many {:entries (vec (repeat 21 (first (:entries valid-body))))}
            result   (handler (telemetry-request {:session {:user/uid "telemetry-uid"}} too-many))]
        (is (= 400 (:status result)))))))


(deftest whatever-a-client-reports-is-small-enough-to-be-accepted
  (let [long-text (apply str (repeat 20000 "x"))
        entry     (assoc (into {} (map (fn [field] [field long-text]))
                               [:message :stack :route :app-version :client-time :user-agent :event-id])
                         :level "error"
                         :breadcrumbs (repeat 100 long-text))]
    (is (not (m/validate schema/telemetry-body {:entries [entry]})))
    (is (m/validate schema/telemetry-body {:entries [(limits/fit entry)]}))))
