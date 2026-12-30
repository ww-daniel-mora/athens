(ns athens.self-hosted.web.auth-surface-test
  "Enforces AUTH_SURFACE.edn (see scripts/auth_surface.clj) as part of the
  normal JVM test suite, not just a script someone has to remember to run:
  every route discovered in source must be a registry entry (no drift in
  either direction), every :auth :none entry must be explicitly
  :signed-off? true, and every entry claiming a real auth gate (:admin,
  :user, :basic-auth) is behaviorally proven, not just declared - an
  unauthenticated request against the REAL, fully-wired ring handler
  (components.web/make-handler) must actually be rejected. This is
  specifically the class of bug this project has hit repeatedly: a route
  or check that LOOKS gated in a docstring/plan but isn't actually wired
  in the running server."
  (:require
    [athens.common-db                      :as common-db]
    [athens.self-hosted.auth-surface       :as auth-surface]
    [athens.self-hosted.components.invitation-mailer :as mailer]
    [athens.self-hosted.components.web     :as web]
    [athens.self-hosted.op-log-test-helpers :as op-log-helpers]
    [athens.self-hosted.secure-store-test-helpers :as helpers]
    [clojure.string                        :as str]
    [clojure.test                          :as t :refer [deftest is testing]]
    [iapetos.collector.jvm                 :as jvm]
    [iapetos.collector.ring                :as iapetos.ring]
    [iapetos.core                          :as prometheus])
  (:import
    (java.io
      ByteArrayInputStream)))


(defn- test-registry
  []
  (-> (prometheus/collector-registry)
      jvm/initialize
      iapetos.ring/initialize))


(def ^:dynamic *secure-store* nil)


(defn- with-secure-store
  [test-fn]
  (helpers/with-store
    (fn [store]
      (binding [*secure-store* store]
        (test-fn)))))


(t/use-fixtures :each with-secure-store)


(defn- test-handler
  "A real, fully-wired ring handler - the same one WebServer/start hands
  to http-kit in production - against a fresh in-memory conn."
  []
  (let [conn   (common-db/create-conn)
        config {:config {:in-memory? true :scim {:token "the-token"}}}]
    (web/make-handler
      {:graphs            {:first-graph {:datascript {:conn conn}
                                         :op-log     (op-log-helpers/new-op-log)}}
       :config            config
       :metrics           {:registry (test-registry)}
       :secure-store      *secure-store*
       :invitation-mailer (mailer/map->SmtpInvitationMailer {:smtp-config {:enabled? false}})})))


(defn- unauthenticated-request
  [handler {:keys [method path]}]
  (handler {:request-method method
            :uri             (str/replace path #":uid" "nonexistent-uid")
            :headers         {}
            :body            (ByteArrayInputStream. (byte-array 0))}))


(deftest no-drift-between-source-and-registry
  (testing "every route auth_surface.clj discovers in source has a matching
            AUTH_SURFACE.edn entry, and vice versa - catches both a new,
            unclassified route and a stale registry entry for a route
            that no longer exists"
    (let [{:keys [undocumented stale]} (auth-surface/diff)]
      (is (empty? undocumented)
          (str "route(s) exist in source with no AUTH_SURFACE.edn entry - classify them: " (pr-str undocumented)))
      (is (empty? stale)
          (str "AUTH_SURFACE.edn entry(ies) have no matching route in source - remove them: " (pr-str stale))))))


(deftest every-unauthenticated-route-is-signed-off
  (testing "AUTH_SURFACE.edn entries with :auth :none must have explicit,
            recorded :signed-off? true - adding an entry to the file is
            not itself approval, per the project instruction this test exists
            to satisfy: unauthenticated routes require sign-off, not just
            a self-authored justification"
    (let [unsigned (auth-surface/unsigned-unauthenticated)]
      (is (empty? unsigned)
          (str "unauthenticated route(s) missing sign-off: " (pr-str (map :path unsigned)))))))


(deftest gated-routes-actually-reject-unauthenticated-requests
  (testing "every AUTH_SURFACE.edn entry claiming a real auth gate is
            behaviorally verified against the actual, fully-wired ring
            handler - not just trusted because the registry says so"
    (let [handler (test-handler)]
      (doseq [{:keys [method path auth] :as entry} (auth-surface/load-allowlist)
              :when (and (#{:get :post :put :patch :delete} method) (not= :none auth))]
        (testing (str (name method) " " path " (" auth ")")
          (let [{:keys [status]} (unauthenticated-request handler entry)]
            (is (contains? #{401 403} status)
                (str "expected an auth rejection (401/403) for unauthenticated " entry
                     ", got status " status))))))))
