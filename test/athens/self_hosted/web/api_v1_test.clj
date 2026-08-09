(ns athens.self-hosted.web.api-v1-test
  (:require
    [athens.common-db                  :as common-db]
    [athens.common-events.graph.atomic :as atomic-graph-ops]
    [athens.common-events.graph.ops    :as graph-ops]
    [athens.common-events.graph.schema :as graph-schema]
    [athens.common.utils               :as common.utils]
    [athens.self-hosted.secure-store   :as secure-store]
    [athens.self-hosted.secure-store-test-helpers :as helpers]
    [athens.self-hosted.web.api-v1     :as api-v1]
    [athens.self-hosted.web.api-v1.schema :as v1-schema]
    [athens.self-hosted.web.assets     :as web.assets]
    [clojure.test                      :as t :refer [deftest is testing]]
    [malli.core                        :as m])
  (:import
    (java.nio.file Files)
    (java.nio.file.attribute FileAttribute)))


(def ^:private in-memory-config
  {:config {:in-memory? true}})


(def ^:dynamic *secure-store* nil)


(defn- with-secure-store
  [test-fn]
  (helpers/with-store
    (fn [store]
      (binding [*secure-store* store]
        (test-fn)))))


(t/use-fixtures :each with-secure-store)


(defn- test-asset-store
  []
  (web.assets/make-store
    {:backend :disk
     :disk    {:base-path (str (Files/createTempDirectory "athens-test-assets" (make-array FileAttribute 0)) "/")}}))


(defn- new-token!
  "Creates an active account with the given role and an active token for it,
   returns the raw token value."
  [_conn uid role]
  (helpers/insert-account! *secure-store*
                           {:uid uid :email (str uid "@example.com")
                            :display-name uid :role role})
  (:token/value (secure-store/create-api-token! *secure-store* uid {})))


(defn- request!
  [handler method uri & [{:keys [token body-params]}]]
  (handler (cond-> {:request-method method :uri uri :headers {}}
             token       (assoc-in [:headers "authorization"] (str "Bearer " token))
             body-params (assoc :body-params body-params))))


(deftest requires-a-valid-bearer-token
  (testing "no header, malformed header, and an unknown/revoked token are all
            rejected outright - same discipline as active-session-user"
    (let [conn    (common-db/create-conn)
          handler (api-v1/make-handler {:conn conn} nil in-memory-config
                                       (test-asset-store) *secure-store*)]
      (is (= 401 (:status (request! handler :get "/api/v1/pages"))))
      (is (= 401 (:status (request! handler :get "/api/v1/pages" {:token "not-a-real-token"}))))
      (is (= 401 (:status (request! handler :get "/api/v1/pages"
                                    {:token "athens_pat_garbage"})))))))


(deftest routes-outside-api-v1-fall-through
  (testing "a reitit ring-handler with no matching route returns nil, so it
            composes with compojure/routes' `some`-based fallthrough - not a
            replacement for the rest of the stack"
    (let [conn    (common-db/create-conn)
          handler (api-v1/make-handler {:conn conn} nil in-memory-config
                                       (test-asset-store) *secure-store*)]
      (is (nil? (handler {:request-method :get :uri "/health-check" :headers {}}))))))


(deftest ops-write-path-round-trip
  (let [conn       (common-db/create-conn)
        handler    (api-v1/make-handler {:conn conn} nil in-memory-config
                                        (test-asset-store) *secure-store*)
        member-tok (new-token! conn "member-uid" :member)
        admin-tok  (new-token! conn "admin-uid" :admin)]

    (testing "a content op succeeds for a :member token"
      (let [result (request! handler :post "/api/v1/ops"
                             {:token member-tok
                              :body-params (atomic-graph-ops/make-page-new-op "Written via API")})]
        (is (= 200 (:status result)))
        (is (= :accepted (get-in result [:body :event/status])))
        (is (some? (common-db/e-by-av @conn :node/title "Written via API")))))

    (testing "a body that doesn't match any known op type is rejected at the
              coercion layer, never reaching submit-op!"
      (let [result (request! handler :post "/api/v1/ops"
                             {:token admin-tok
                              :body-params {:op/type :not/a-real-op :op/atomic? true :op/args {}}})]
        (is (= 400 (:status result)))))))


(deftest read-endpoints-reflect-written-content
  (let [conn      (common-db/create-conn)
        handler   (api-v1/make-handler {:conn conn} nil in-memory-config
                                       (test-asset-store) *secure-store*)
        admin-tok (new-token! conn "admin-uid" :admin)
        block-uid (common.utils/gen-block-uid)]

    (request! handler :post "/api/v1/ops"
             {:token admin-tok :body-params (atomic-graph-ops/make-page-new-op "Read Me")})
    (request! handler :post "/api/v1/ops"
             {:token admin-tok
              :body-params (graph-ops/build-block-new-op @conn block-uid
                                                          {:relation :last :page/title "Read Me"})})
    (request! handler :post "/api/v1/ops"
             {:token admin-tok :body-params (graph-ops/build-block-save-op @conn block-uid "hello world")})

    (testing "GET /api/v1/pages lists it"
      (let [result (request! handler :get "/api/v1/pages" {:token admin-tok})]
        (is (= 200 (:status result)))
        (is (some #(= "Read Me" (:node/title %)) (get-in result [:body :pages])))))

    (testing "GET /api/v1/pages/:title reads it, 404s when missing"
      (let [found (request! handler :get "/api/v1/pages/Read%20Me" {:token admin-tok})
            missing (request! handler :get "/api/v1/pages/Does%20Not%20Exist" {:token admin-tok})]
        (is (= 200 (:status found)))
        (is (= 404 (:status missing)))))

    (testing "GET /api/v1/blocks/:uid reads it, 404s when missing"
      (let [found (request! handler :get (str "/api/v1/blocks/" block-uid) {:token admin-tok})
            missing (request! handler :get "/api/v1/blocks/nonexistent-uid" {:token admin-tok})]
        (is (= 200 (:status found)))
        (is (= "hello world" (get-in found [:body :block/string])))
        (is (= 404 (:status missing)))))

    (testing "GET /api/v1/blocks/:uid/reactions is empty for a block with none"
      (let [result (request! handler :get (str "/api/v1/blocks/" block-uid "/reactions") {:token admin-tok})]
        (is (= 200 (:status result)))
        (is (= {} (get-in result [:body :reactions])))))

    (testing "GET /api/v1/comments and /api/v1/tasks are empty with no comments/tasks yet"
      (is (= [] (get-in (request! handler :get "/api/v1/comments" {:token admin-tok}) [:body :comments])))
      (is (= [] (get-in (request! handler :get "/api/v1/tasks" {:token admin-tok}) [:body :tasks]))))))


(def ^:private sample-op-by-type
  "One minimal, schema-valid instance per atomic op type - the fixture the
   drift-contract test below walks. Kept next to atomic-op-types itself
   conceptually: every entry here corresponds 1:1 to an enum value, and the
   test fails loudly if either side gets a new entry the other doesn't."
  {:block/new             (atomic-graph-ops/make-block-new-op (common.utils/gen-block-uid)
                                                               {:page/title "X" :relation :last})
   :block/save            (atomic-graph-ops/make-block-save-op (common.utils/gen-block-uid) "s")
   :block/open            (atomic-graph-ops/make-block-open-op (common.utils/gen-block-uid) true)
   :block/remove          (atomic-graph-ops/make-block-remove-op (common.utils/gen-block-uid))
   :block/move            (atomic-graph-ops/make-block-move-op (common.utils/gen-block-uid)
                                                                {:page/title "X" :relation :last})
   :page/new              (atomic-graph-ops/make-page-new-op "X")
   :page/rename           (atomic-graph-ops/make-page-rename-op "X" "Y")
   :page/merge            (atomic-graph-ops/make-page-merge-op "X" "Y")
   :page/remove           (atomic-graph-ops/make-page-remove-op "X")
   :shortcut/new          (atomic-graph-ops/make-shortcut-new-op "X")
   :shortcut/remove       (atomic-graph-ops/make-shortcut-remove-op "X")
   :shortcut/move         (atomic-graph-ops/make-shortcut-move-op "X" {:page/title "Y" :relation :before})
   :asset/create          (atomic-graph-ops/make-asset-create-op "hash" "photo.png" "image/png" 42)})


(deftest every-atomic-op-type-is-reachable-via-ops-body-schema
  (testing "structural anti-drift contract: every op type in the single
            source of truth (atomic-op-types) is either covered by a
            fixture here that validates against POST /api/v1/ops' own body
            schema (v1-schema/ops-body, literally graph-schema/atomic-op -
            the exact schema the endpoint coerces against) or is on an
            explicit denylist below. There is no denylist today - every
            op type is reachable by construction, since /api/v1/ops
            accepts any op the shared WS schema validates."
    (let [all-types (rest graph-schema/atomic-op-types)
          denylist  #{}]
      (testing "no type is silently missing a fixture"
        (is (= (set all-types) (set (keys sample-op-by-type)))))
      (doseq [op-type all-types]
        (testing (str op-type " is reachable via /api/v1/ops or explicitly denylisted")
          (if (contains? denylist op-type)
            (is true "explicitly denylisted, not required to validate")
            (is (m/validate v1-schema/ops-body (get sample-op-by-type op-type))
                (str op-type " fixture does not validate against the /api/v1/ops body schema"))))))))
