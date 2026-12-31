(ns athens.self-hosted.web.api-v1-test
  (:require
    [athens.common-db                                :as common-db]
    [athens.common-events.graph.schema               :as graph-schema]
    [athens.common.utils                             :as common.utils]
    [athens.features.accounts.core                   :as accounts]
    [athens.features.api-tokens.core                 :as api-tokens]
    [athens.features.meaning.core                    :as meaning]
    [athens.features.membership.core                 :as membership]
    [athens.self-hosted.auth-surface                 :as auth-surface]
    [athens.self-hosted.components.invitation-mailer :as mailer]
    [athens.self-hosted.history                      :as history]
    [athens.self-hosted.op-log-test-helpers          :as op-log-helpers]
    [athens.self-hosted.secure-store-test-helpers    :as helpers]
    [athens.self-hosted.web.api-v1                   :as api-v1]
    [athens.self-hosted.web.api-v1.reference         :as reference]
    [athens.self-hosted.web.api-v1.schema            :as v1-schema]
    [athens.self-hosted.web.assets                   :as web.assets]
    [clojure.data.json                               :as json]
    [clojure.set                                     :as set]
    [clojure.string                                  :as string]
    [clojure.test                                    :as t :refer [deftest is testing]]
    [datascript.core                                 :as d]
    [malli.core                                      :as m]
    [next.jdbc                                       :as jdbc]
    [org.httpkit.server                              :as http])
  (:import
    (java.nio.file
      Files)
    (java.nio.file.attribute
      FileAttribute)))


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
     :disk    {:base-path (str (Files/createTempDirectory "athens-test-assets" (make-array FileAttribute 0)) "/")}}
    nil
    nil))


(defn- disabled-mailer
  "A stub for every test that doesn't exercise admin invite-creation -
   invitation-url must still work (link invites don't need SMTP at all,
   see api-v1.admin's namespace docstring), but sending an actual email
   is never expected to be reached in these tests."
  []
  (reify mailer/InvitationMailer
    (enabled? [_] false)

    (configured [_] nil)

    (invitation-url [_ raw-token] (str "https://athens.example.com/#/invite/" raw-token))

    (send-invitation-email! [_ _ _] (throw (ex-info "unexpected send in a disabled-mailer test" {})))))


(defn- fake-mailer
  [send-fn]
  (reify mailer/InvitationMailer
    (enabled? [_] true)

    (configured [_] {:address "smtp://mail.example.com:25" :sender "athens@example.com"})

    (invitation-url [_ raw-token] (str "https://athens.example.com/#/invite/" raw-token))

    (send-invitation-email! [_ invite raw-token] (send-fn invite raw-token))))


(defn- new-token!
  "Creates an active account with the given role and an active token for it,
   returns the raw token value."
  [_conn uid role]
  (helpers/insert-account! *secure-store*
                           {:uid uid :email (str uid "@example.com")
                            :display-name uid :role role})
  (:token/value (api-tokens/make! *secure-store* uid {:access :write})))


(defn- new-session!
  "Creates an active account with the given role. Returns its session."
  [_conn uid role]
  (helpers/insert-account! *secure-store*
                           {:uid uid :email (str uid "@example.com")
                            :display-name uid :role role})
  {:user/uid uid})


(defn- request!
  "session, when given, is a map matching what a real Ring session looks
   like once wrap-session has populated it (at least :user/uid) - the same
   shape sign-in/signed-in already reads via (:session request),
   letting these tests exercise session-cookie resolution without a real
   HTTP round-trip through login/Set-Cookie (that's a socket-level concern,
   covered separately in components/web_test.clj)."
  [handler method uri & [{:keys [token session body-params query-params]}]]
  (handler (cond-> {:request-method method :uri uri :headers {} :query-params (or query-params {})}
             token       (assoc-in [:headers "authorization"] (str "Bearer " token))
             session     (assoc :session session)
             body-params (assoc :body-params body-params))))


(defn- ops
  "The body of a request that changes the graph."
  [& ops]
  {:ops (vec ops)})


(deftest requires-a-valid-bearer-token
  (testing "no header, malformed header, and an unknown/revoked token are all
            rejected outright - same discipline as sign-in/signed-in"
    (let [conn    (common-db/create-conn)
          handler (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                       (test-asset-store) *secure-store* (disabled-mailer))]
      (is (= 401 (:status (request! handler :get "/api/v1/pages"))))
      (is (= 401 (:status (request! handler :get "/api/v1/pages" {:token "not-a-real-token"}))))
      (is (= 401 (:status (request! handler :get "/api/v1/pages"
                                    {:token "athens_pat_garbage"})))))))


(deftest blocks-by-meaning
  (let [conn  (common-db/create-conn)
        with  (fn [meaning]
                (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                     (test-asset-store) *secure-store* (disabled-mailer) {:meaning meaning}))
        token (new-token! conn "ann" :member)
        get!  (fn [handler query]
                (request! handler :get "/api/v1/blocks" {:token token :query-params query}))
        on    (with ::meaning)
        said  (atom nil)]
    (request! on :post "/api/v1/ops"
              {:token token :body-params (apply ops {:type "page/new" :title "House"}
                                                (mapcat (fn [[uid text]]
                                                          [{:type "block/new" :uid uid :position {:title "House" :relation "last"}}
                                                           {:type "block/save" :uid uid :string text}])
                                                        {"a" "The boiler man comes" "b" "Radiator is cold" "c" "Tomatoes"}))})
    (with-redefs [meaning/like (fn [& args] (reset! said args) [["b" 0.8] ["a" 0.6]])]
      (testing "come the closest first, each with its score"
        (is (= [["b" 0.8] ["a" 0.6]] (map (juxt :uid :score) (get-in (get! on {"like" "heating"}) [:body :data]))))
        (is (= [::meaning "heating"] (take 2 @said))))
      (testing "come in parts"
        (let [start  (get! on {"like" "heating" "limit" "1"})
              cursor (get-in start [:body :meta :nextCursor])]
          (is (= ["b"] (map :uid (get-in start [:body :data]))))
          (is (= ["a"] (map :uid (get-in (get! on {"like" "heating" "cursor" cursor}) [:body :data]))))
          (testing "of which each is for the same text"
            (is (= 400 (:status (get! on {"like" "cooling" "cursor" cursor})))))))
      (testing "can be filtered like all others"
        (is (= ["a"] (map :uid (get-in (get! on {"like" "heating" "text" "boiler"}) [:body :data])))))
      (testing "have no centre, and need a text"
        (is (= [400 400 400 400] (map #(:status (get! on (merge {"like" "heating"} %)))
                                      [{"near" "House"} {"nearBlock" "a"} {"at" "1" "near" "House"} {"like" " "}])))))
    (testing "are not there when the installation has no such search"
      (is (= [409 "urn:athens:problem:no-search-by-meaning"]
             ((juxt :status (comp :type :body)) (get! (with nil) {"like" "heating"})))))
    (testing "are away for a while when the service or the ledger is, and that names no address"
      (doseq [type [:meaning/not-ready :meaning/other-dimensions :ai-service/unanswered :ai-service/refused :fluree/unanswered]]
        (with-redefs [meaning/like (fn [& _] (throw (ex-info "The service did not answer" {:type type :url "http://secret"})))]
          (let [{:keys [status body]} (get! on {"like" "heating"})]
            (is (= 503 status) type)
            (is (string/includes? (:detail body) "search by meaning") type)
            (is (not (string/includes? (pr-str body) "secret")))))))))


(deftest page-history
  (let [conn    (common-db/create-conn)
        handler (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                     (test-asset-store) *secure-store* (disabled-mailer))
        token   (new-token! conn "ann" :member)
        get!    (fn [uri & [query]]
                  (handler {:request-method :get :uri uri :query-params (or query {})
                            :headers {"authorization" (str "Bearer " token)}}))
        post!   #(request! handler :post "/api/v1/ops" {:token token :body-params (ops %)})
        seqs    #(map :seq (get-in % [:body :data]))]
    (post! {:type "page/new" :title "Plan"})
    (post! {:type "block/new" :uid "a" :position {:title "Plan" :relation "first"}})
    (post! {:type "block/save" :uid "a" :string "one"})
    (post! {:type "block/save" :uid "a" :string "two"})
    (testing "the changes, newest first, in pieces"
      (is (= [4 3 2 1] (seqs (get! "/api/v1/pages/Plan/history"))))
      (let [start  (get! "/api/v1/pages/Plan/history" {"limit" "2"})
            cursor (get-in start [:body :meta :nextCursor])]
        (is (= [4 3] (seqs start)))
        (is (= [2 1] (seqs (get! "/api/v1/pages/Plan/history" {"limit" "2" "cursor" cursor}))))
        (is (= 400 (:status (get! "/api/v1/pages" {"cursor" cursor})))))
      (is (= #{"ann"} (into #{} (map :user) (get-in (get! "/api/v1/pages/Plan/history") [:body :data]))))
      (is (= 400 (:status (get! "/api/v1/pages/Plan/history" {"limit" "0"})))))
    (testing "the page after a change"
      (is (= ["Plan" 1] ((juxt :title :childCount) (:body (get! "/api/v1/pages/Plan/history/3")))))
      (is (= [["one" nil nil]] (map (juxt :string :property :created) (get-in (get! "/api/v1/blocks" {"near" "Plan" "at" "3"}) [:body :data]))))
      (is (= [] (get-in (get! "/api/v1/blocks" {"near" "Plan" "at" "1"}) [:body :data])))
      (is (= [404 404 400 400 400]
             (map #(:status (get! "/api/v1/blocks" %)) [{"near" "Plan" "at" "99"} {"near" "None" "at" "1"} {"at" "1"}
                                                        {"near" "Plan" "at" "3" "text" "one"} {"near" "Plan" "at" "3" "distance" "1"}])))
      (post! {:type "block/new" :uid "b" :position {:uid "a" :relation "first"}})
      (post! {:type "block/save" :uid "b" :string "under it"})
      (post! {:type "block/new" :uid "c" :position {:title "Plan" :relation "last"}})
      (post! {:type "page/rename" :title "Plan" :to "Later"})
      (let [uid   (get-in (get! "/api/v1/pages/Later") [:body :uid])
            uids  #(map :uid (get-in (get! "/api/v1/blocks" %) [:body :data]))
            start (get! "/api/v1/blocks" {"near" "Later" "at" "7" "limit" "1"})
            next  {"near" "Later" "cursor" (get-in start [:body :meta :nextCursor])}]
        (is (= "Plan" (get-in (get! "/api/v1/pages/Later/history/3") [:body :title])) "with the title that it had")
        (is (= ["a" "b" "c"] (uids {"nearBlock" uid "at" "7"}) (uids {"near" "Later" "at" "7"})))
        (is (= ["a" "c"] (uids {"near" "Later" "at" "7" "depth" "1"})))
        (is (= ["a" "c" "b"] (uids {"near" "Later" "at" "7" "order" "nearest"})))
        (is (= ["b" "c"] (uids (assoc next "at" "7"))))
        (is (= [400 400 400] (map #(:status (get! "/api/v1/blocks" %)) [next (assoc next "at" "6") {"nearBlock" "a" "at" "7"}])))
        (testing "is made once for all its parts, also when others write meanwhile"
          (let [made (atom 0)
                page history/page]
            (with-redefs [history/page (fn [& args] (swap! made inc) (apply page args))]
              (post! {:type "page/new" :title "Else"})
              (let [first-part (get! "/api/v1/blocks" {"near" "Later" "at" "7" "limit" "1"})]
                (post! {:type "page/new" :title "More"})
                (is (= ["b"] (map :uid (get-in (get! "/api/v1/blocks" {"near" "Later" "at" "7" "limit" "1" "cursor" (get-in first-part [:body :meta :nextCursor])})
                                               [:body :data]))))
                (is (= 1 @made))))))))
    (testing "what is not there"
      (is (= [404 404 400] (map (comp :status get!) ["/api/v1/pages/None/history" "/api/v1/pages/Plan/history/99" "/api/v1/pages/Plan/history/x"]))))
    (testing "not without an account"
      (is (= [401 401] (map #(:status (request! handler :get %)) ["/api/v1/pages/Plan/history" "/api/v1/pages/Plan/history/3"]))))))


(deftest routes-outside-api-v1-fall-through
  (testing "a reitit ring-handler with no matching route returns nil, so it
            composes with compojure/routes' `some`-based fallthrough - not a
            replacement for the rest of the stack"
    (let [conn    (common-db/create-conn)
          handler (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                       (test-asset-store) *secure-store* (disabled-mailer))]
      (is (nil? (handler {:request-method :get :uri "/health-check" :headers {}}))))))


(deftest ops-write-path-round-trip
  (let [conn       (common-db/create-conn)
        handler    (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                        (test-asset-store) *secure-store* (disabled-mailer))
        member-tok (new-token! conn "member-uid" :member)
        admin-tok  (new-token! conn "admin-uid" :admin)]

    (testing "a content op succeeds for a :member token"
      (let [result (request! handler :post "/api/v1/ops"
                             {:token member-tok
                              :body-params (ops {:type "page/new" :title "Written via API"})})]
        (is (= 200 (:status result)))
        (is (pos-int? (get-in result [:body :seq])))
        (is (some? (common-db/e-by-av @conn :node/title "Written via API")))))

    (testing "a body that doesn't match any known op type is rejected at the
              coercion layer, never reaching submit-op!"
      (let [result (request! handler :post "/api/v1/ops"
                             {:token admin-tok
                              :body-params (ops {:type "not/a-real-op"})})]
        (is (= 400 (:status result)))))))


(deftest read-endpoints-reflect-written-content
  (let [conn      (common-db/create-conn)
        handler   (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                       (test-asset-store) *secure-store* (disabled-mailer))
        admin-tok (new-token! conn "admin-uid" :admin)
        block-uid (common.utils/gen-block-uid)]

    (request! handler :post "/api/v1/ops"
              {:token admin-tok :body-params (ops {:type "page/new" :title "Read Me"})})
    (request! handler :post "/api/v1/ops"
              {:token admin-tok
               :body-params (ops {:type "block/new" :uid block-uid :position {:title "Read Me" :relation "last"}})})
    (request! handler :post "/api/v1/ops"
              {:token admin-tok :body-params (ops {:type "block/save" :uid block-uid :string "hello world"})})

    (testing "GET /api/v1/pages lists it"
      (let [result (request! handler :get "/api/v1/pages" {:token admin-tok})]
        (is (= 200 (:status result)))
        (is (some #(= "Read Me" (:title %)) (get-in result [:body :data])))))

    (testing "GET /api/v1/pages/:title reads it, 404s when missing"
      (let [found (request! handler :get "/api/v1/pages/Read%20Me" {:token admin-tok})
            missing (request! handler :get "/api/v1/pages/Does%20Not%20Exist" {:token admin-tok})]
        (is (= 200 (:status found)))
        (is (= 404 (:status missing)))))

    (testing "GET /api/v1/blocks/:uid reads it, 404s when missing"
      (let [found (request! handler :get (str "/api/v1/blocks/" block-uid) {:token admin-tok})
            missing (request! handler :get "/api/v1/blocks/nonexistent-uid" {:token admin-tok})]
        (is (= 200 (:status found)))
        (is (= "hello world" (get-in found [:body :string])))
        (is (= 404 (:status missing)))))

    (testing "a list of a type, with pages in it, is read to its end"
      (request! handler :post "/api/v1/ops"
                {:token admin-tok
                 :body-params (apply ops {:type "page/new" :title ":entity/type"}
                                     (mapcat (fn [title]
                                               [{:type "page/new" :title title}
                                                {:type "block/new" :uid (str "type-" title) :position {:title title :property ":entity/type"}}
                                                {:type "block/save" :uid (str "type-" title) :string "[[Book]]"}])
                                             ["B1" "B2" "B3"]))})
      (let [get! #(request! handler :get "/api/v1/types/Book/blocks" {:token admin-tok :query-params (cond-> {"limit" "1"} % (assoc "cursor" %))})
            all  (take 5 (iteration get! :vf (comp :title first :data :body) :kf (comp :nextCursor :meta :body)))]
        (is (= #{"B1" "B2" "B3"} (set all)))
        (is (= 3 (count all)))))

    (testing "a link in a text makes its page"
      (is (= 200 (:status (request! handler :get "/api/v1/pages/Book" {:token admin-tok}))))
      (is (= 3 (some #(when (= "Book" (:title %)) (:linkCount %))
                     (get-in (request! handler :get "/api/v1/pages" {:token admin-tok}) [:body :data])))))

    (testing "GET /api/v1/blocks finds blocks in the whole graph"
      (let [get! #(request! handler :get (str "/api/v1/blocks" %1) {:token admin-tok :query-params %2})]
        (is (= [["hello world" "Read Me" []]]
               (map (juxt :string (comp :title :page) :path) (get-in (get! "" {"text" "WORLD"}) [:body :data]))))
        (is (= [] (get-in (get! "" {"text" "mars"}) [:body :data])))
        (is (= [] (get-in (get! "" {"text" "world" "editedBefore" "2020-01-01T00:00:00Z"}) [:body :data])))
        (is (= 400 (:status (get! "" {"editedFrom" "yesterday"}))))
        (is (= 400 (:status (get! "" {"editedFrom" "+1000000000-12-31T23:59:59Z"}))))))

    (testing "GET /api/v1/blocks reads what is around a centre"
      (request! handler :post "/api/v1/ops"
                {:token admin-tok
                 :body-params (ops {:type "page/new" :title "Trip"}
                                   {:type "block/new" :uid "t1" :position {:title "Trip" :relation "last"}}
                                   {:type "block/save" :uid "t1" :string "to [[Read Me]]"}
                                   {:type "block/new" :uid "t2" :position {:uid "t1" :relation "last"}}
                                   {:type "block/save" :uid "t2" :string "by bus"}
                                   {:type "block/new" :uid "t3" :position {:uid "t1" :property "Book"}}
                                   {:type "block/save" :uid "t3" :string "soon"}
                                   {:type "block/new" :uid "t4" :position {:title "Trip" :relation "last"}}
                                   {:type "block/save" :uid "t4" :string "home"})})
      (let [get!  #(request! handler :get "/api/v1/blocks" {:token admin-tok :query-params %})
            uids  #(map :uid (get-in (get! %) [:body :data]))
            trip  (get-in (request! handler :get "/api/v1/pages/Trip" {:token admin-tok}) [:body :uid])
            parts (fn [query]
                    (mapcat identity (iteration #(get! (cond-> (assoc query "limit" "1") % (assoc "cursor" %)))
                                                :vf (comp :data :body) :kf (comp :nextCursor :meta :body))))]
        (is (= [["t1" trip nil 1 2] ["t3" "t1" "Book" 2 0] ["t2" "t1" nil 2 0] ["t4" trip nil 1 0]]
               (map (juxt :uid :parent :property :depth :childCount) (get-in (get! {"near" "Trip"}) [:body :data]))))
        (is (= ["t1" "t4" "t3" "t2"] (uids {"near" "Trip" "order" "nearest"})))
        (is (= ["t1" "t4"] (uids {"near" "Trip" "depth" "1"})))
        (is (= ["t1" "t3" "t2"] (uids {"nearBlock" "t1"})))
        (is (= ["t1" "t3" "t2" "t4" block-uid] (uids {"near" "Trip" "distance" "1"})))
        (is (= ["t2"] (uids {"near" "Trip" "text" "BUS"})))
        (is (= ["t3"] (uids {"near" "Trip" "property" "Book"})))
        (is (= ["t1"] (uids {"near" "Trip" "linksTo" "Read Me"})))
        (is (= [] (uids {"near" "Trip" "editedBefore" "2020-01-01T00:00:00Z" "editedFrom" "2019-01-01T00:00:00Z"})))
        (is (= ["t1" "t3" "t2" "t4"] (uids {"nearBlock" trip})))
        (is (= [["Trip" "t1"]] (map (juxt (comp :title :page) :parent) (get-in (get! {"nearBlock" "t2"}) [:body :data])))
            "a block that is under another one is on the page of that")
        (is (= ["t1" "t3" "t2" "t4" block-uid] (map :uid (parts {"near" "Trip" "distance" "1"}))))
        (testing "or around several pages, in the order in which they are asked for"
          (is (= [block-uid "t1" "t3" "t2" "t4"]
                 (uids {"near" ["Read Me" "Trip"]})
                 (uids {"near" ["Read Me" "Trip" "Read Me"]})
                 (map :uid (parts {"near" ["Read Me" "Trip"]}))))
          (is (= ["t1" "t3" "t2" "t4" block-uid] (uids {"near" ["Trip" "Read Me"]})))
          (is (= [404 "No page titled \"None\", \"Nowhere\"."]
                 ((juxt :status (comp :detail :body)) (get! {"near" ["None" "Trip" "Nowhere"]}))))
          (is (= [400 400] (map (comp :status get!) [{"near" ["Trip" "Read Me"] "at" "3"}
                                                     {"near" (map str (range 51))}]))))
        (testing "and refuses what makes no sense, also a place in another list"
          (is (= [400 400 400 400 404 404]
                 (map (comp :status get!) [{"depth" "1"} {"order" "nearest"} {"near" "Trip" "order" "random"}
                                           {"near" "Trip" "nearBlock" "t1"} {"near" "None"} {"nearBlock" "none"}])))
          (let [cursor (get-in (get! {"near" "Trip" "limit" "1"}) [:body :meta :nextCursor])]
            (is (= [200 400 400] (map (comp :status get!) [{"near" "Trip" "cursor" cursor}
                                                           {"near" "Trip" "cursor" cursor "depth" "1"}
                                                           {"cursor" cursor}])))
            (is (= 400 (:status (get! {"near" "Trip" "cursor" cursor "text" "bus"}))))))))

    (testing "GET /api/v1/pages has only those around a page when asked"
      (let [get! #(request! handler :get "/api/v1/pages" {:token admin-tok :query-params %})]
        (is (= [["Read Me" 1] ["Trip" 0]] (map (juxt :title :distance) (get-in (get! {"near" "Trip"}) [:body :data]))))
        (is (= ["B1" "Book"] (map :title (get-in (get! {"near" "B1"}) [:body :data]))))
        (is (= ["B1" "B2" "B3" "Book"] (map :title (get-in (get! {"near" "B1" "distance" "2"}) [:body :data]))))
        (is (every? :editedAt (get-in (get! {"near" "Trip" "distance" "0"}) [:body :data])))
        (is (= [["Trip" 0]] (map (juxt :title :distance) (get-in (get! {"near" "Trip" "distance" "0"}) [:body :data]))))
        (is (= [["B1" 0] ["Book" 1] ["Read Me" 1] ["Trip" 0]]
               (map (juxt :title :distance) (get-in (get! {"near" ["Trip" "B1"]}) [:body :data]))))
        (is (= [400 404] (map (comp :status get!) [{"distance" "1"} {"near" "None"}])))))

    (testing "GET /api/v1/links says which page links to which"
      (let [get!  #(request! handler :get "/api/v1/links" {:token admin-tok :query-params %})
            pairs (fn [result] (set (map (juxt (comp :title :from) (comp :title :to) :blocks) (get-in result [:body :data]))))]
        (is (= #{["B1" "Book" 1] ["B2" "Book" 1] ["B3" "Book" 1] ["Trip" "Read Me" 1]} (pairs (get! {}))))
        (is (= #{["B1" "Book" 1]} (pairs (get! {"near" "B1"}))))
        (is (= 3 (count (pairs (get! {"near" "B1" "distance" "2"})))))
        (is (= 4 (count (take 5 (iteration #(get! (cond-> {"limit" "1"} % (assoc "cursor" %)))
                                           :vf (comp seq :data :body) :kf (comp :nextCursor :meta :body))))))
        (is (= 401 (:status (request! handler :get "/api/v1/links" {}))))
        (is (= 404 (:status (get! {"near" "No such page"}))))
        (is (= 400 (:status (get! {"distance" "6"}))))))

    (testing "what is not even a list of names is refused too"
      (doseq [body [5 true "abc" [1 2]]]
        (is (= 400 (:status (request! handler :get "/api/v1/whoami" {:token admin-tok :body-params body})))))
      (let [deep (.encodeToString (java.util.Base64/getUrlEncoder) (.getBytes (apply str (repeat 40000 "["))))]
        (is (= 400 (:status (request! handler :get "/api/v1/pages" {:token admin-tok :query-params {"cursor" deep}}))))))

    (testing "a name that a route does not know is refused, not left out"
      (doseq [[method uri sent] [[:get "/api/v1/blocks" {:query-params {"linkTo" "Read Me"}}]
                                 [:post "/api/v1/ops" {:body-params (assoc (ops {:type "page/new" :title "Not made"}) :ID "x")}]
                                 [:post "/api/v1/ops" {:query-params {"dryRun" "true"} :body-params (ops {:type "page/new" :title "Not made"})}]
                                 [:post "/api/v1/ops" {:body-params (ops {:type "page/new" :title "Not made" :string "text"})}]
                                 [:post "/api/v1/ops" {:body-params (ops {:type "page/new" :title "Not made"}
                                                                         {:type "block/new" :uid "n" :position {:title "Not made" :relation "last" :index 0}})}]
                                 [:post "/api/v1/ops" {:body-params (ops {:type "page/new" :title "Not made"}
                                                                         {:type "block/new" :uid "n" :position {:title "Not made" :uid "x" :relation "last"}})}]
                                 [:get "/api/v1/whoami" {:query-params {"full" "true"}}]]
              :let [{:keys [status body]} (request! handler method uri (assoc sent :token admin-tok))]]
        (is (= 400 status))
        (is (seq (:errors body))))
      (is (nil? (common-db/get-page-uid @conn "Not made"))))

    (testing "links count for what one request may do"
      (is (= 400 (:status (request! handler :post "/api/v1/ops"
                                    {:token admin-tok
                                     :body-params (ops {:type "block/save" :uid block-uid :string (apply str (map #(str "[[" % "]]") (range 2000)))})})))))

    (testing "GET /api/v1/comments and /api/v1/types/{name}/blocks are empty with no comments/typed blocks yet"
      (is (= [] (get-in (request! handler :get "/api/v1/comments" {:token admin-tok}) [:body :data])))
      (is (= [] (get-in (request! handler :get "/api/v1/types/Task/blocks" {:token admin-tok}) [:body :data]))))))


(def ^:private every-op
  "One of each type that the API has, in an order in which the graph can take them."
  [{:type "page/new" :title "A"}
   {:type "page/new" :title "B"}
   {:type "page/new" :title "C"}
   {:type "page/new" :title "Due"}
   {:type "page/new" :title "About"}
   {:type "block/new" :uid "one" :position {:title "A" :relation "first"}}
   {:type "block/save" :uid "one" :string "[[B]]"}
   {:type "block/new" :uid "two" :position {:uid "one" :relation "after"}}
   {:type "block/new" :uid "due" :position {:uid "one" :property "Due"}}
   {:type "block/new" :uid "about" :position {:title "A" :property "About"}}
   {:type "block/open" :uid "one" :open false}
   {:type "block/move" :uid "two" :position {:uid "one" :relation "last"}}
   {:type "block/remove" :uid "about"}
   {:type "shortcut/new" :title "A"}
   {:type "shortcut/new" :title "B"}
   {:type "shortcut/move" :title "B" :position {:title "A" :relation "before"}}
   {:type "shortcut/remove" :title "A"}
   {:type "page/rename" :title "B" :to "Renamed"}
   {:type "page/merge" :title "C" :to "A"}
   {:type "page/new" :title "D"}
   {:type "page/remove" :title "D"}])


(deftest dual-auth-produces-identical-actor
  (testing "the same account authenticated via session cookie or via PAT
            Bearer token resolves to the identical actor map at
            GET /api/v1/whoami, which also says what the token may do -
            docs/adr/0003's core guarantee"
    (let [conn      (common-db/create-conn)
          handler   (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                         (test-asset-store) *secure-store* (disabled-mailer))
          admin-tok (new-token! conn "admin-uid" :admin)
          via-token (request! handler :get "/api/v1/whoami" {:token admin-tok})
          via-session (request! handler :get "/api/v1/whoami" {:session {:user/uid "admin-uid"}})]
      (is (= 200 (:status via-token) (:status via-session)))
      (is (= (:body via-token) (assoc (:body via-session) :access "write")))
      (is (= "admin" (get-in via-token [:body :role]))))))


(deftest session-alone-reaches-a-real-graph-route
  (testing "dual auth isn't whoami-only - an ordinary graph write/read works
            via session cookie with no Bearer token at all"
    (let [conn    (common-db/create-conn)
          handler (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                       (test-asset-store) *secure-store* (disabled-mailer))]
      (helpers/insert-account! *secure-store*
                               {:uid "admin-uid" :email "admin-uid@example.com"
                                :display-name "admin-uid" :role :admin})
      (let [write (request! handler :post "/api/v1/ops"
                            {:session {:user/uid "admin-uid"}
                             :body-params (ops {:type "page/new" :title "Via Session"})})]
        (is (= 200 (:status write)))
        (is (pos-int? (get-in write [:body :seq])))
        (is (some? (common-db/e-by-av @conn :node/title "Via Session")))))))


(deftest neither-credential-is-rejected
  (testing "no token and no session - 401, no anonymous fallthrough"
    (let [conn    (common-db/create-conn)
          handler (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                       (test-asset-store) *secure-store* (disabled-mailer))]
      (is (= 401 (:status (request! handler :get "/api/v1/whoami")))))))


(deftest errors-use-rfc9457-shape
  (testing "a 404 (page not found) returns real RFC 9457 Problem Details
            fields, not the older bare {:error string} shape"
    (let [conn      (common-db/create-conn)
          handler   (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                         (test-asset-store) *secure-store* (disabled-mailer))
          admin-tok (new-token! conn "admin-uid" :admin)
          result    (request! handler :get "/api/v1/pages/Does%20Not%20Exist" {:token admin-tok})]
      (is (= 404 (:status result)))
      (is (= "urn:athens:problem:not-found" (get-in result [:body :type])))
      (is (= "Not found" (get-in result [:body :title])))
      (is (= 404 (get-in result [:body :status])))
      (is (string? (get-in result [:body :detail])))
      (is (m/validate v1-schema/problem (:body result))))))


(deftest tokens-are-made-listed-and-revoked-with-the-session
  (let [conn    (common-db/create-conn)
        handler (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                     (test-asset-store) *secure-store* (disabled-mailer))
        session (new-session! conn "admin-uid" :admin)
        create! #(request! handler :post "/api/v1/tokens" {:session session :body-params %})
        token   (:body (create! {:displayName "Automation" :access "read"}))]
    (is (= 401 (:status (request! handler :get "/api/v1/tokens"))))
    (is (= "read" (:access token)))
    (is (.startsWith ^String (:value token) "athens_pat_"))
    (testing "what a token may do has to be said"
      (is (= 400 (:status (create! {:displayName "Automation"}))))
      (is (= 400 (:status (create! {:access "admin"})))))
    (testing "the list never has the token itself"
      (let [listed (get-in (request! handler :get "/api/v1/tokens" {:session session}) [:body :data])]
        (is (= [["Automation" "read" nil]] (map (juxt :displayName :access :value) listed)))))
    (testing "a revoked token stops working"
      (is (= 200 (:status (request! handler :get "/api/v1/whoami" {:token (:value token)}))))
      (testing "and its person sees that it was used"
        (is (string? (get-in (request! handler :get "/api/v1/tokens" {:session session}) [:body :data 0 :lastUsedAt]))))
      (is (= 204 (:status (request! handler :delete (str "/api/v1/tokens/" (:uid token)) {:session session}))))
      (is (= 401 (:status (request! handler :get "/api/v1/whoami" {:token (:value token)})))))))


(def ^:private open-to-tokens
  "All that a token may do. A route that is not here refuses every token."
  {:read  #{[:get "/api/v1/whoami"] [:get "/api/v1/pages"] [:get "/api/v1/pages/:title"]
            [:get "/api/v1/pages/:title/history"] [:get "/api/v1/pages/:title/history/:seq"]
            [:get "/api/v1/blocks"] [:get "/api/v1/blocks/:uid"] [:get "/api/v1/links"]
            [:get "/api/v1/comments"] [:get "/api/v1/types/:title/blocks"]
            [:get "/api/v1/users"] [:get "/api/v1/users/:uid/photos/:photo"] [:get "/api/v1/assets/:hash"] [:get "/api/v1/graphs"]}
   :write #{[:post "/api/v1/ops"] [:post "/api/v1/assets"]}})


(deftest a-token-does-no-more-than-it-may
  (let [conn     (common-db/create-conn)
        handler  (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                      (test-asset-store) *secure-store* (disabled-mailer))
        _admin   (new-session! conn "admin-uid" :admin)
        token    #(:token/value (api-tokens/make! *secure-store* "admin-uid" {:access %}))
        reader   (token :read)
        writer   (token :write)
        refused? (fn [token [method path]]
                   (= 403 (:status (request! handler method (string/replace path #":\w+" "1") {:token token}))))
        routes   (for [{:keys [method path auth]} (auth-surface/load-allowlist)
                       :when (and (= :dual-auth auth) (string/starts-with? path "/api/v1/"))]
                   [method path])]
    (is (= (set/union (:read open-to-tokens) (:write open-to-tokens))
           (set (remove #(refused? writer %) routes))))
    (is (= (:read open-to-tokens)
           (set (remove #(refused? reader %) routes))))
    (testing "a session next to the token does not help"
      (is (= 403 (:status (request! handler :get "/api/v1/tokens" {:token writer :session {:user/uid "admin-uid"}})))))
    (testing "a refused change is not made"
      (is (= 403 (:status (request! handler :post "/api/v1/ops" {:token reader :body-params (ops {:type "page/new" :title "No"})}))))
      (is (nil? (common-db/e-by-av @conn :node/title "No"))))))


(deftest access-from-the-provider-is-like-a-token
  (let [conn    (common-db/create-conn)
        issuer  "https://idp.example.com"
        read    (fn [token]
                  (case token
                    "reads"  {:issuer issuer :subject "ann" :access :read :client "agent"}
                    "writes" {:issuer issuer :subject "ann" :access :write :client "agent"}
                    "nobody" {:issuer issuer :subject "bob" :access :write}
                    "silent" (throw (ex-info "The OIDC provider did not answer" {:type :oidc/unanswered}))
                    nil))
        handler (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                     (test-asset-store) *secure-store* (disabled-mailer) {:read-access-token read})
        _admin  (new-session! conn "admin-uid" :admin)
        status  (fn [token method path & [body]]
                  (:status (request! handler method path (cond-> {:token token} body (assoc :body-params body)))))
        change  (ops {:type "page/new" :title "From an agent"})]
    (testing "an account that is not connected gets nothing"
      (is (= 401 (status "writes" :get "/api/v1/whoami"))))
    (accounts/connect! *secure-store* "admin-uid" {:issuer issuer :subject "ann"})
    (is (= ["admin-uid" "read"] ((juxt :uid :access) (:body (request! handler :get "/api/v1/whoami" {:token "reads"})))))
    (is (= 403 (status "reads" :post "/api/v1/ops" change)))
    (is (= 200 (status "writes" :post "/api/v1/ops" change)))
    (testing "not even that of an admin has to do with accounts"
      (is (= 403 (status "writes" :get "/api/v1/admin/users") (status "writes" :get "/api/v1/tokens"))))
    (testing "its person sees the agent, and the agent does not see the list"
      (is (= [["agent" nil "write" true]]
             (map (juxt :client :name :access (comp string? :lastUsedAt))
                  (get-in (request! handler :get "/api/v1/agents" {:session {:user/uid "admin-uid"}}) [:body :data]))))
      (is (= 403 (status "reads" :get "/api/v1/agents"))))
    (is (= 401 (status "nobody" :get "/api/v1/whoami") (status "else" :get "/api/v1/whoami")))
    (is (= 503 (status "silent" :get "/api/v1/whoami")))
    (testing "nor is anyone let in without a provider"
      (let [alone (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                       (test-asset-store) *secure-store* (disabled-mailer))]
        (is (= 401 (:status (request! alone :get "/api/v1/whoami" {:token "writes"}))))))))


(deftest token-revocation-is-owner-scoped-under-api-v1
  (testing "another active account's attempt to revoke someone else's token
            gets a non-enumerating 404, not a 403 that would confirm the
            uid exists - matches web/tokens.clj's existing discipline"
    (let [conn        (common-db/create-conn)
          handler     (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                           (test-asset-store) *secure-store* (disabled-mailer))
          _admin-tok  (new-token! conn "admin-uid" :admin)
          _member-tok (new-token! conn "member-uid" :member)
          owned       (api-tokens/make! *secure-store* "admin-uid" {:access :read})]
      (is (= 404 (:status
                   (request! handler :delete
                             (str "/api/v1/tokens/" (:token/uid owned))
                             {:session {:user/uid "member-uid"}}))))
      (is (some? (api-tokens/account-of *secure-store* (:token/value owned)))))))


(deftest v1-auth-bootstrap-requires-token-and-closes-after-first-account
  (testing "mirrors web/auth.clj's own bootstrap gating - missing/wrong
            tokens never create an account, the configured token succeeds
            exactly once"
    (let [conn    (common-db/create-conn)
          config  (assoc-in in-memory-config [:config :bootstrap-token] "pinned-secret")
          handler (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) config (test-asset-store) *secure-store* (disabled-mailer))
          body    {:email "admin@example.com" :password "a sufficiently long password"
                   :displayName "Admin"}]
      (is (= 403 (:status (request! handler :post "/api/v1/auth/bootstrap" {:body-params body}))))
      (is (= 403 (:status (request! handler :post "/api/v1/auth/bootstrap"
                                    {:body-params (assoc body :bootstrapToken "wrong")}))))
      (is (false? (accounts/any? *secure-store*)))
      (testing "spaces and line breaks from copying do not matter"
        (is (= 201 (:status (request! handler :post "/api/v1/auth/bootstrap"
                                      {:body-params (assoc body :bootstrapToken " pinned-secret\n")})))))
      (is (= 403 (:status (request! handler :post "/api/v1/auth/bootstrap"
                                    {:body-params (assoc body :email "second@example.com"
                                                         :bootstrapToken "pinned-secret")})))))))


(deftest v1-auth-malformed-login-is-an-authentication-failure-not-a-server-error
  (let [conn    (common-db/create-conn)
        handler (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config (test-asset-store) *secure-store* (disabled-mailer))]
    (helpers/bootstrap-admin! *secure-store*)
    (is (= 401 (:status (request! handler :post "/api/v1/auth/login"
                                  {:body-params {:email "not-an-email" :password "wrong"}}))))))


(deftest v1-auth-login-establishes-a-usable-session
  (testing "the :session a successful login returns is the same shape
            sign-in/signed-in reads - round-tripped through a real
            dual-auth graph route, not just asserted on its own shape"
    (let [conn    (common-db/create-conn)
          handler (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config (test-asset-store) *secure-store* (disabled-mailer))
          admin   (helpers/bootstrap-admin! *secure-store*)
          logged-in (request! handler :post "/api/v1/auth/login"
                              {:body-params {:email (:user/email admin) :password "correct horse battery staple"}})]
      (is (= 200 (:status logged-in)))
      (is (= (:user/uid admin) (get-in logged-in [:body :uid])))
      (let [whoami (request! handler :get "/api/v1/whoami" {:session (:session logged-in)})]
        (is (= 200 (:status whoami)))
        (is (= (:user/uid admin) (get-in whoami [:body :uid])))))))


(deftest connecting-to-single-sign-on-asks-for-the-password
  (let [with-oidc (fn [oidc]
                    (api-v1/make-handler {:conn (common-db/create-conn)} (op-log-helpers/new-op-log)
                                         (cond-> in-memory-config oidc (assoc-in [:config :oidc] {:issuer "https://idp.example.com"}))
                                         (test-asset-store) *secure-store* (disabled-mailer)))
        handler   (with-oidc true)
        connect   (fn [handler session password]
                    (request! handler :post "/api/v1/auth/connect" {:session session :body-params {:password password}}))
        right     "correct horse battery staple"
        session   {:user/uid (:user/uid (helpers/bootstrap-admin! *secure-store*))}]
    (is (= 401 (:status (connect handler nil right))))
    (is (= 404 (:status (connect (with-oidc false) session right))))
    (let [refused (connect handler session "a wrong password")]
      (is (= 403 (:status refused)))
      (is (nil? (:session refused))))
    (let [accepted (connect handler session right)]
      (is (= 204 (:status accepted)))
      (is (= (:user/uid session) (get-in accepted [:session :user/uid])))
      (is (:oidc/connect-until (:session accepted))))
    (testing "guesses are limited as they are for signing in"
      (is (= 429 (:status (last (repeatedly 12 #(connect handler session "a wrong password")))))))))


(deftest v1-auth-session-discovery-advertises-oidc-without-claiming-an-identity
  (let [conn    (common-db/create-conn)
        config  (assoc-in in-memory-config [:config :oidc] {:issuer "https://idp.example.com"})
        handler (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) config (test-asset-store) *secure-store* (disabled-mailer))
        result  (request! handler :get "/api/v1/auth/session")]
    (is (= 401 (:status result)))
    (is (true? (get-in result [:body :oidcEnabled])))
    (is (true? (get-in result [:body :bootstrapAvailable])))))


(deftest the-session-says-which-ai-services-there-are
  (let [admin   (helpers/bootstrap-admin! *secure-store*)
        enabled (fn [services]
                  (let [handler (api-v1/make-handler {:conn (common-db/create-conn)} (op-log-helpers/new-op-log)
                                                     (update in-memory-config :config merge services)
                                                     (test-asset-store) *secure-store* (disabled-mailer))
                        session (:session (request! handler :post "/api/v1/auth/login"
                                                    {:body-params {:email (:user/email admin) :password "correct horse battery staple"}}))]
                    (-> (request! handler :get "/api/v1/auth/session" {:session session})
                        :body
                        ((juxt :transcriptionEnabled :textCleanupEnabled :pageSuggestionsEnabled :searchByMeaningEnabled)))))]
    (is (= [true false false false] (enabled {:transcription {:url "http://whisper/v1" :model "small"}})))
    (is (= [false true false false] (enabled {:language-model {:url "http://llama/v1" :model "small" :text-cleanup? true}})))
    (is (= [false false true false] (enabled {:language-model {:url "http://llama/v1" :model "small" :page-suggestions? true}})))
    (is (= [false false false true] (enabled {:embeddings {:url "http://embeddings/v1" :model "small"}})))
    (is (= [false false false false] (enabled {:language-model {:url "" :model "small" :text-cleanup? true :page-suggestions? true}})))
    (is (= [false false false false] (enabled nil)))
    (is (= [false false false false] (enabled {:transcription {:url "" :model ""} :text-cleanup {:url "" :model ""} :embeddings {:url "" :model ""}})))))


(deftest the-session-says-who-answers-questions
  (let [admin (helpers/bootstrap-admin! *secure-store*)
        ask   (fn [settings]
                (let [handler (api-v1/make-handler {:conn (common-db/create-conn)} (op-log-helpers/new-op-log)
                                                   (assoc-in in-memory-config [:config :language-model] settings)
                                                   (test-asset-store) *secure-store* (disabled-mailer))]
                  (get-in (request! handler :get "/api/v1/auth/session" {:session {:user/uid (:user/uid admin)}}) [:body :ask] :none)))
        all   {:url "https://llm.example.com:8443/v1" :model "small" :key "secret" :ask? true :mcp-url "http://mcp/mcp"}]
    (testing "with the model and where it runs, and no key or path"
      (is (= {:model "small" :host "llm.example.com"} (ask all))))
    (testing "or with nil when the model, the switch or the MCP server is missing"
      (doseq [missing [{:url ""} {:ask? false} {:mcp-url nil}]]
        (is (nil? (ask (merge all missing))) missing)))))


(deftest v1-auth-session-discovery-advertises-smtp-capability
  (testing "SMTP capability is derived from the injected InvitationMailer,
            not re-parsed from env - covers both the 401 (no session) and
            200 (real session) response shapes, matching how oidc-enabled?
            is already surfaced on both."
    (let [conn         (common-db/create-conn)
          admin        (helpers/bootstrap-admin! *secure-store*)
          session      (:session (request! (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                                                (test-asset-store) *secure-store* (disabled-mailer))
                                           :post "/api/v1/auth/login"
                                           {:body-params {:email (:user/email admin) :password "correct horse battery staple"}}))
          no-mailer    (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                            (test-asset-store) *secure-store* (disabled-mailer))
          with-mailer  (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                            (test-asset-store) *secure-store* (fake-mailer (fn [_ _])))]
      (is (false? (get-in (request! no-mailer :get "/api/v1/auth/session") [:body :smtpEnabled])))
      (is (true? (get-in (request! with-mailer :get "/api/v1/auth/session") [:body :smtpEnabled])))
      (is (false? (get-in (request! no-mailer :get "/api/v1/auth/session" {:session session}) [:body :smtpEnabled])))
      (is (true? (get-in (request! with-mailer :get "/api/v1/auth/session" {:session session}) [:body :smtpEnabled]))))))


(deftest v1-session-says-whether-people-can-sign-up
  (let [admin   (helpers/bootstrap-admin! *secure-store*)
        session {:user/uid (:user/uid admin)}
        said    (fn [oidc]
                  (get-in (request! (api-v1/make-handler {:conn (common-db/create-conn)} (op-log-helpers/new-op-log)
                                                         (assoc-in in-memory-config [:config :oidc] oidc)
                                                         (test-asset-store) *secure-store* (disabled-mailer))
                                    :get "/api/v1/auth/session" {:session session})
                          [:body :signUpEnabled]))]
    (is (true? (said {:allow-sign-up? true})))
    (is (false? (said {:allow-sign-up? "false"})))
    (is (false? (said nil)))))


(deftest v1-auth-logout-clears-session
  (let [conn    (common-db/create-conn)
        handler (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config (test-asset-store) *secure-store* (disabled-mailer))
        result  (request! handler :post "/api/v1/auth/logout")]
    (is (= 204 (:status result)))
    (is (contains? result :session))
    (is (nil? (:session result)))))


(deftest v1-auth-complete-invite-round-trip
  (let [conn    (common-db/create-conn)
        handler (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config (test-asset-store) *secure-store* (disabled-mailer))
        admin   (helpers/bootstrap-admin! *secure-store*)
        invite  (membership/invite! *secure-store* (:user/uid admin) {:kind :link :role :member :graph "first"})
        result  (request! handler :post "/api/v1/auth/complete-invite"
                          {:body-params {:inviteToken (:invite/token invite)
                                         :email "member@example.com"
                                         :displayName "Member"
                                         :password "a sufficiently long password"}})]
    (is (= 201 (:status result)))
    (is (= "member" (get-in result [:body :role])))))


(deftest v1-admin-non-admin-actor-is-rejected
  (testing "no route-level admin gate here - the rejection comes from
            accounts/all's own require-admin!"
    (let [conn    (common-db/create-conn)
          handler (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                       (test-asset-store) *secure-store* (disabled-mailer))
          member  (new-session! conn "member-uid" :member)
          result  (request! handler :get "/api/v1/admin/users" {:session member})]
      (is (= 403 (:status result)))
      (is (= "urn:athens:problem:admin-required" (get-in result [:body :type]))))))


(deftest v1-admin-link-and-email-invitations-have-distinct-secret-surfaces
  (testing "POST /api/v1/admin/invites dispatches on :kind - the one
            canonical invite-creation route (docs/adr/0005, the old direct
            /invites/link and /invites/email bypass routes were removed,
            not just renamed). Link creation returns its raw URL exactly
            on creation; email creation sends the token but never returns
            it or its URL; an unrecognized :kind is a 400."
    (let [conn       (common-db/create-conn)
          admin  (new-session! conn "admin-uid" :admin)
          delivered  (atom nil)
          mailer     (fake-mailer
                       (fn [invite raw-token]
                         (reset! delivered {:invite invite :raw-token raw-token})
                         {:attempts 1}))
          handler    (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                          (test-asset-store) *secure-store* mailer)]
      (testing "link creation"
        (let [response (request! handler :post "/api/v1/admin/invites"
                                 {:session admin :body-params {:kind "link" :role "member" :graph "first"}})]
          (is (= 201 (:status response)))
          (is (re-find #"athens_inv_" (get-in response [:body :url])))))
      (testing "email creation"
        (let [response (request! handler :post "/api/v1/admin/invites"
                                 {:session admin
                                  :body-params {:kind "email" :email "invitee@example.com" :role "member" :graph "first"}})
              rendered (pr-str response)]
          (is (= 201 (:status response)))
          (is (.startsWith ^String (:raw-token @delivered) "athens_inv_"))
          (is (not (re-find (re-pattern (:raw-token @delivered)) rendered)))
          (is (not (contains? (:body response) :url)))
          (is (= "sent" (get-in response [:body :emailDeliveryStatus])))))
      (testing "an invite that names no graph is refused, and not one to the first graph"
        (let [before (count (membership/invites *secure-store* "admin-uid"))]
          (doseq [graph [{} {:graph nil}]]
            (is (= 400 (:status (request! handler :post "/api/v1/admin/invites"
                                          {:session admin :body-params (merge {:kind "link" :role "member"} graph)})))))
          (is (= before (count (membership/invites *secure-store* "admin-uid"))))))
      (testing "unrecognized kind"
        (is (= 400 (:status (request! handler :post "/api/v1/admin/invites"
                                      {:session admin :body-params {:kind "not-a-kind" :role "member" :graph "first"}}))))))))


(deftest v1-admin-expected-delivery-failure-revokes-without-revealing-the-secret
  (let [conn      (common-db/create-conn)
        admin (new-session! conn "admin-uid" :admin)
        raw-token (atom nil)
        mailer    (fake-mailer
                    (fn [_invite token]
                      (reset! raw-token token)
                      (throw (ex-info "transport details"
                                      {:invitation-mailer/error :delivery-failed
                                       :attempts 3
                                       :error-code :network-transient}))))
        handler   (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                       (test-asset-store) *secure-store* mailer)
        response  (request! handler :post "/api/v1/admin/invites"
                            {:session admin :body-params {:kind "email" :email "failed@example.com" :role "member" :graph "first"}})
        invites   (membership/invites *secure-store* "admin-uid")
        failed    (some #(when (= "failed@example.com" (:invite/email %)) %) invites)]
    (is (= 503 (:status response)))
    (is (not (re-find (re-pattern @raw-token) (pr-str response))))
    (is (= :failed (:invite/email-delivery-status failed)))
    (is (= [3 "network-transient"] ((juxt :invite/email-delivery-attempts :invite/email-last-error-code) failed)))
    (is (= ["urn:athens:problem:delivery-failed" "Invitation email delivery failed; the invitation was revoked."]
           ((juxt :type :detail) (:body response))))
    (is (some? (:invite/revoked-at failed)))))


(deftest v1-admin-resend-and-another-error-of-the-mailer
  (let [conn      (common-db/create-conn)
        admin     (new-session! conn "admin-uid" :admin)
        broken?   (atom false)
        mailer    (fake-mailer
                    (fn [_invite _token]
                      (if @broken?
                        (throw (ex-info "SMTP is set up wrong" {:invitation-mailer/error :invalid-config}))
                        {:attempts 2})))
        handler   (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                       (test-asset-store) *secure-store* mailer)
        sent      (request! handler :post "/api/v1/admin/invites"
                            {:session admin :body-params {:kind "email" :email "again@example.com" :role "member" :graph "first"}})
        resend!   #(request! handler :post (str "/api/v1/admin/invites/" (get-in % [:body :uid]) "/resend")
                             {:session admin})
        again     (resend! sent)]
    (is (= [201 "sent" 2] [(:status again) (get-in again [:body :emailDeliveryStatus]) (get-in again [:body :emailDeliveryAttempts])]))
    (reset! broken? true)
    (testing "an error that is not one of delivery leaves the invite pending"
      (let [response (resend! again)]
        (is (= 503 (:status response)))
        (is (= "urn:athens:problem:invalid-config" (get-in response [:body :type])))
        (is (= [nil :pending]
               ((juxt :invite/revoked-at :invite/email-delivery-status)
                (first (membership/invites *secure-store* "admin-uid")))))))))


(deftest v1-admin-role-and-revoke-round-trip
  (testing "promote/demote (PATCH) and revoke (DELETE) on the account's one
            canonical location (docs/adr/0005), mirroring web/admin.clj's
            former SecureStore-backed behavior, returned through the safe
            account that athens.features.accounts.core returns (no password-hash/oidc
            fields leaked)"
    (let [conn       (common-db/create-conn)
          admin  (new-session! conn "admin-uid" :admin)
          _member    (new-session! conn "member-uid" :member)
          token      (:token/value (api-tokens/make! *secure-store* "member-uid" {:access :read}))
          handler    (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                          (test-asset-store) *secure-store* (disabled-mailer))]
      (testing "promote"
        (let [result (request! handler :patch "/api/v1/users/member-uid"
                               {:session admin :body-params {:role "admin"}})]
          (is (= 200 (:status result)))
          (is (= "admin" (get-in result [:body :role])))
          (is (not-any? #{:passwordHash :password} (keys (:body result))))))
      (testing "revoke"
        (let [result (request! handler :delete "/api/v1/users/member-uid" {:session admin})]
          (is (= {:status 204} (select-keys result [:status :body])))
          (is (= "revoked" (some #(when (= "member-uid" (:uid %)) (:status %))
                                 (get-in (request! handler :get "/api/v1/admin/users" {:session admin}) [:body :data]))))))
      (testing "the revoked account's own token stops authenticating"
        (is (= 401 (:status (request! handler :get "/api/v1/whoami" {:token token}))))))))


(deftest v1-admin-last-admin-cannot-be-demoted-or-revoked
  (let [conn      (common-db/create-conn)
        admin (new-session! conn "admin-uid" :admin)
        handler   (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                       (test-asset-store) *secure-store* (disabled-mailer))]
    (is (= 409 (:status (request! handler :patch "/api/v1/users/admin-uid"
                                  {:session admin :body-params {:role "member"}}))))
    (is (= 409 (:status (request! handler :delete "/api/v1/users/admin-uid" {:session admin}))))))


(deftest v1-a-new-display-name
  (let [conn    (common-db/create-conn)
        session (new-session! conn "ann-uid" :member)
        saved   (atom [])
        handler (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log)
                                     in-memory-config (test-asset-store) *secure-store* (disabled-mailer)
                                     {:rename! (fn [account new-name change-name!]
                                                 (swap! saved conj [(:user/uid account) new-name])
                                                 (change-name!))})
        change! #(request! handler :patch "/api/v1/users/ann-uid" {:session session :body-params %})]
    (testing "goes through `:rename!`"
      (is (= [200 "Anna"] ((juxt :status (comp :displayName :body)) (change! {:displayName "Anna"}))))
      (is (= [["ann-uid" "Anna"]] @saved)))
    (testing "is refused for an account with single sign-on, before anything is renamed"
      (jdbc/execute-one! (:datasource *secure-store*)
                         ["UPDATE accounts SET auth_method = 'oidc', password_hash = NULL, oidc_issuer = 'i', oidc_subject = 's'
                           WHERE user_uid = 'ann-uid'"])
      (is (= [409 "urn:athens:problem:name-of-provider"] ((juxt :status (comp :type :body)) (change! {:displayName "Mine"}))))
      (is (= 200 (:status (change! {:displayName "Anna"}))))
      (is (not-any? #{"Mine"} (map second @saved))))))


(deftest v1-users-account-update-non-admin-cannot-touch-another-account
  (testing "PATCH /users/:uid takes an arbitrary target uid, unlike the old
            self-only POST /users/profile - a non-admin naming a uid other
            than their own must be rejected, not silently succeed
            (docs/adr/0005's one new authorization check)"
    (let [conn        (common-db/create-conn)
          admin  (new-session! conn "admin-uid" :admin)
          member  (new-session! conn "member-uid" :member)
          _other  (new-session! conn "other-uid" :member)
          handler     (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                           (test-asset-store) *secure-store* (disabled-mailer))]
      (is (= 403 (:status (request! handler :patch "/api/v1/users/other-uid"
                                    {:session member :body-params {:displayName "Hijacked"}}))))
      (is (= 403 (:status (request! handler :patch "/api/v1/users/member-uid"
                                    {:session member :body-params {:role "admin"}}))))
      (testing "and sees nothing of it by asking for no change"
        (is (= 403 (:status (request! handler :patch "/api/v1/users/admin-uid" {:session member :body-params {}})))))
      (testing "an admin hears that an account is not there"
        (is (= 404 (:status (request! handler :patch "/api/v1/users/nobody" {:session admin :body-params {}})))))
      (testing "a change is made as a whole or not at all"
        (is (= 409 (:status (request! handler :patch "/api/v1/users/admin-uid"
                                      {:session admin :body-params {:displayName "New" :role "member"}}))))
        (is (= "admin-uid" (:user/display-name (accounts/active *secure-store* "admin-uid"))))
        (is (= 400 (:status (request! handler :patch "/api/v1/users/other-uid"
                                      {:session admin :body-params {:displayName " " :role "admin"}}))))
        (is (= :member (:user/role (accounts/active *secure-store* "other-uid")))))
      (testing "an account that was taken away cannot be changed"
        (request! handler :delete "/api/v1/users/other-uid" {:session admin})
        (is (= 409 (:status (request! handler :patch "/api/v1/users/other-uid"
                                      {:session admin :body-params {:displayName "Back"}})))))
      (testing "but a member can still update their own display-name"
        (is (= 200 (:status (request! handler :patch "/api/v1/users/member-uid"
                                      {:session member :body-params {:displayName "Me"}}))))))))


(defn- alone
  "What the API says of a service with these facts, when it has one provider."
  [{:keys [model address hasKey] :as facts}]
  (merge {:changed [] :provider nil :choices [] :providers [{:id nil :name nil :model model :address address :hasKey hasKey}]} facts))


(deftest v1-admin-instance-status-is-admin-only-and-reflects-real-facts
  (let [conn       (common-db/create-conn)
        config     (-> in-memory-config
                       (assoc-in [:config :oidc] {:issuer "https://idp.example.com"})
                       (assoc-in [:config :assets] {:backend :disk})
                       ;; Nothing listens on port 1.
                       (assoc-in [:config :language-model] {:url "http://127.0.0.1:1/v1" :model "m"}))
        admin  (new-session! conn "admin-uid" :admin)
        member (new-session! conn "member-uid" :member)
        handler    (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) config
                                        (test-asset-store) *secure-store* (fake-mailer (fn [_ _])))
        result     (request! handler :get "/api/v1/admin/instance" {:session admin})]
    (is (= 200 (:status result)))
    (is (string? (get-in result [:body :version])))
    (is (true? (get-in result [:body :oidcEnabled])))
    (is (true? (get-in result [:body :smtpEnabled])))
    (is (= "disk" (get-in result [:body :assetsBackend])))
    (is (pos? (get-in result [:body :uploadLimitBytes])))
    (is (false? (get-in result [:body :metricsEnabled])))
    (is (= {:datascript true :opLog true :secureStore true}
           (get-in result [:body :health])))
    (is (= {:languageModel "noAnswer" :transcription "off" :embeddings "off"}
           (get-in result [:body :aiServices])))
    (is (= {:languageModel (alone {:model "m" :address "http://127.0.0.1:1/v1" :hasKey false :textCleanup false :pageSuggestions false :ask nil})
            :transcription (alone {:model nil :address nil :hasKey false})
            :embeddings    nil
            :singleSignOn  {:address "https://idp.example.com" :signUp false}
            :directory     nil
            :email         {:address "smtp://mail.example.com:25" :sender "athens@example.com" :publicUrl nil :username nil :hasPassword false :changed []}
            :files         {:address nil :bucket nil}
            :notes         nil
            :encrypted     false}
           (get-in result [:body :setup])))
    (testing "non-admin gets 403, not the facts"
      (is (= 403 (:status (request! handler :get "/api/v1/admin/instance" {:session member})))))))


(deftest an-admin-changes-the-setup
  (let [asked   (atom [])
        server  (http/run-server (fn [{:keys [headers body]}]
                                   (swap! asked conj [(get headers "authorization") (:model (json/read-str (slurp body) :key-fn keyword))])
                                   {:status 200 :body "{\"choices\": [{\"message\": {\"role\": \"assistant\", \"content\": \"Better.\"}}]}"})
                                 {:port 0 :legacy-return-value? false :ip "127.0.0.1"})
        address (str "http://127.0.0.1:" (http/server-port server) "/v1")
        conn    (common-db/create-conn)
        admin   (new-session! conn "admin-uid" :admin)
        member  (new-session! conn "member-uid" :member)
        config  (-> in-memory-config
                    (assoc-in [:config :assets] {:backend :disk})
                    ;; Nothing listens on port 1.
                    (assoc-in [:config :language-model] {:url "http://127.0.0.1:1/v1" :model "configured" :key "CONFIGURED" :text-cleanup? true}))
        mailer  (mailer/map->SmtpInvitationMailer {:smtp-config {:enabled? false} :secure-store *secure-store*})
        handler (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) config (test-asset-store) *secure-store* mailer)
        change! (fn [wanted & {:keys [session] :or {session admin}}]
                  (request! handler :patch "/api/v1/admin/instance/setup" {:session session :body-params wanted}))
        provider! (fn [method id body & [session]]
                    (request! handler method (str "/api/v1/admin/instance/setup/providers" (when id (str "/" id)))
                              (cond-> {:session (or session admin)} body (assoc :body-params body))))
        rewrite #(:status (request! handler :post "/api/v1/rewrites" {:session member :body-params {:kind "cleanUp" :text "um"}}))
        has     (fn [k] (get-in (request! handler :get "/api/v1/auth/session" {:session member}) [:body k]))]
    (try
      (testing "and the next text goes to the new address, without the key of the old one"
        (is (= 503 (rewrite)))
        (let [{:keys [status body]} (change! {:languageModel {:address address}})]
          (is (= 200 status))
          (is (= (alone {:model "configured" :address address :hasKey false :textCleanup true :pageSuggestions false :ask nil :changed ["address"]})
                 (:languageModel body))))
        (is (= 200 (rewrite)))
        (is (= [[nil "configured"]] @asked)))
      (testing "with a key that is used and never shown"
        (let [response (change! {:languageModel {:key "TYPED" :model "other"}})]
          (is (true? (get-in response [:body :languageModel :hasKey])))
          (is (= ["address" "key" "model"] (get-in response [:body :languageModel :changed])))
          (is (not (string/includes? (pr-str response (request! handler :get "/api/v1/admin/instance" {:session admin})) "TYPED"))))
        (is (= 200 (rewrite)))
        (is (= ["Bearer TYPED" "other"] (last @asked))))
      (testing "and everyone's session says what there is now"
        (is (true? (has :textCleanupEnabled)))
        (change! {:languageModel {:textCleanup false}})
        (is (false? (has :textCleanupEnabled)))
        (is (= 404 (rewrite)))
        (is (false? (has :transcriptionEnabled)))
        (change! {:transcription {:address address}})
        (is (false? (has :transcriptionEnabled)) "not before it has a model")
        (change! {:transcription {:model "ears"}})
        (is (true? (has :transcriptionEnabled))))
      (testing "and email is on once all is there"
        (change! {:email {:address "smtp://mail.example.com:587" :sender "athens@example.com"}})
        (is (false? (has :smtpEnabled)))
        (is (= {:address "smtp://mail.example.com:587" :sender "athens@example.com" :publicUrl "https://athens.example.com"
                :username nil :hasPassword false :changed ["address" "publicUrl" "sender"]}
               (get-in (change! {:email {:publicUrl "https://athens.example.com"}}) [:body :email])))
        (is (true? (has :smtpEnabled))))
      (testing "back to the configuration with null"
        (is (= (alone {:model "configured" :address "http://127.0.0.1:1/v1" :hasKey true :textCleanup true :pageSuggestions false :ask nil})
               (get-in (change! {:languageModel {:address nil :model nil :textCleanup nil}}) [:body :languageModel]))))
      (testing "and adds a provider, which is used at once, and switches between them"
        (let [added (provider! :post nil {:service "languageModel" :name "Words" :address address :model "w" :key "ADDED"})
              id    (get-in added [:body :languageModel :provider])]
          (is (= 201 (:status added)))
          (is (= {:model "w" :address address :hasKey true} (select-keys (get-in added [:body :languageModel]) [:model :address :hasKey])))
          (is (= [{:id nil :name nil :model "configured" :address "http://127.0.0.1:1/v1" :hasKey true}
                  {:id id :name "Words" :model "w" :address address :hasKey true}]
                 (get-in added [:body :languageModel :providers])))
          (is (not (string/includes? (pr-str added) "ADDED")))
          (is (= 200 (rewrite)))
          (is (= ["Bearer ADDED" "w"] (last @asked)))
          (is (= 200 (:status (provider! :patch id {:model "w2"}))))
          (is (= 200 (rewrite)))
          (is (= ["Bearer ADDED" "w2"] (last @asked)))
          (is (nil? (get-in (change! {:languageModel {:provider nil}}) [:body :languageModel :provider])))
          (is (= 503 (rewrite)) "the configured one, where nothing listens")
          (change! {:languageModel {:provider id}})
          (is (= 200 (rewrite)))
          (testing "and only an admin does"
            (is (= [403 403 403] (map :status [(provider! :post nil {:service "transcription" :name "x" :address address :model "m"} member)
                                               (provider! :patch id {:model "x"} member) (provider! :delete id nil member)]))))
          (testing "and what cannot be used is refused"
            (doseq [body [{:service "email" :name "x" :address address :model "m"} {:service "transcription" :name "x" :address "ftp://x" :model "m"}
                          {:service "transcription" :address address :model "m"} {:service "transcription" :name "x" :address address :model "m" :key "two words"}]]
              (is (= 400 (:status (provider! :post nil body))) (pr-str body)))
            (is (= 400 (:status (provider! :patch id {:address "x"}))))
            (is (= 400 (:status (provider! :patch id {:model nil})))))
          (is (= 1 (count (get-in (provider! :delete id nil) [:body :languageModel :providers]))))
          (is (= [404 404 404] (map :status [(provider! :delete id nil) (provider! :patch id {:model "x"}) (change! {:languageModel {:provider id}})])))))
      (testing "but not to what cannot be used, and then nothing changes"
        (doseq [wanted [{:languageModel {:address "no address"}} {:languageModel {:address "http://user:pass@host/v1"}}
                        {:languageModel {:key "two words"}} {:transcription {:model "a\nb"}} {:transcription {:address "ftp://host"}}
                        {:email {:address "http://mail"}} {:email {:sender "nobody"}} {:email {:publicUrl "http://athens"}}
                        {:email {:adress "smtp://mail"}} {:languageModel {:model "new" :address "x"}}]]
          (is (= 400 (:status (change! wanted))) (pr-str wanted)))
        (is (= [] (get-in (request! handler :get "/api/v1/admin/instance" {:session admin}) [:body :setup :languageModel :changed]))))
      (testing "and nobody else can"
        (is (= 403 (:status (change! {:languageModel {:model "x"}} :session member))))
        (is (= 401 (:status (change! {:languageModel {:model "x"}} :session nil)))))
      (finally @(http/server-stop! server)))))


(deftest v1-admin-features-update-round-trips-through-session
  (testing "an admin PATCH is immediately visible to any account's own
            /auth/session read - the flags gate UI for every user, not
            just admins"
    (let [conn       (common-db/create-conn)
          admin  (new-session! conn "admin-uid" :admin)
          member (new-session! conn "member-uid" :member)
          handler    (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                          (test-asset-store) *secure-store* (disabled-mailer))]
      (is (= 403 (:status (request! handler :patch "/api/v1/admin/features"
                                    {:session member :body-params {:reactions true}}))))
      (let [updated (request! handler :patch "/api/v1/admin/features"
                              {:session admin :body-params {:reactions true :coverPhoto true}})]
        (is (= 200 (:status updated)))
        (is (= {:queries false :reactions true :notifications false
                :properties false :coverPhoto true :comments false}
               (:body updated))))
      (let [session (request! handler :get "/api/v1/auth/session" {:session {:user/uid "member-uid"}})]
        (is (true? (get-in session [:body :instanceFeatures :reactions])))
        (is (true? (get-in session [:body :instanceFeatures :coverPhoto])))
        (is (false? (get-in session [:body :instanceFeatures :queries])))))))


(deftest v1-users-directory-is-not-admin-only
  (testing "any active account (either credential form), not just admins,
            can read the narrow uid/display-name directory - matches
            web/users.clj's own wrap-require-user (any user, not
            wrap-require-admin)"
    (let [conn       (common-db/create-conn)
          handler    (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                          (test-asset-store) *secure-store* (disabled-mailer))
          member (new-session! conn "member-uid" :member)
          result     (request! handler :get "/api/v1/users" {:session member})]
      (is (= 200 (:status result)))
      (is (= #{"member-uid"} (set (map :uid (get-in result [:body :data])))))
      (is (every? #(= #{:uid :displayName :photo} (set (keys %)))
                  (get-in result [:body :data]))))))


(deftest the-photo-of-a-person
  (let [conn     (common-db/create-conn)
        handler  (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                      (test-asset-store) *secure-store* (disabled-mailer))
        _admin   (new-session! conn "admin-uid" :admin)
        member   (new-session! conn "member-uid" :member)
        get'     (fn [path options] (request! handler :get (str "/api/v1/users" path) options))
        photo-of (fn [uid] (:photo (some #(when (= uid (:uid %)) %) (get-in (get' "" {:session member}) [:body :data]))))]
    (accounts/put-photo! *secure-store* "admin-uid" {:id "p1" :jpeg (byte-array [1 2 3])})
    (testing "is in the list of people, by its id"
      (is (= ["p1" nil] (map photo-of ["admin-uid" "member-uid"]))))
    (testing "is a picture that a browser keeps, for everyone in the graph"
      (let [{:keys [status headers body]} (get' "/admin-uid/photos/p1" {:session member})]
        (is (= [200 "image/jpeg" "private, max-age=31536000, immutable"] [status (get headers "Content-Type") (get headers "Cache-Control")]))
        (is (= [1 2 3] (vec (.readAllBytes ^java.io.InputStream body))))))
    (testing "is not found under another id, or for someone without one"
      (is (= [404 404 404] (map #(:status (get' % {:session member})) ["/admin-uid/photos/p2" "/member-uid/photos/p1" "/nobody/photos/p1"]))))
    (testing "is for nobody who is not signed in"
      (is (= 401 (:status (get' "/admin-uid/photos/p1" {})))))))


(deftest v1-users-profile-update-round-trip
  (let [conn       (common-db/create-conn)
        handler    (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                        (test-asset-store) *secure-store* (disabled-mailer))
        member (new-session! conn "member-uid" :member)
        result     (request! handler :patch "/api/v1/users/member-uid"
                             {:session member :body-params {:displayName "New Name"}})]
    (is (= 200 (:status result)))
    (is (= "New Name" (get-in result [:body :displayName])))
    (is (= "New Name"
           (:displayName
             (some #(when (= "member-uid" (:uid %)) %)
                   (get-in (request! handler :get "/api/v1/users" {:session member}) [:body :data])))))))


(deftest v1-users-profile-update-rejects-a-blank-display-name
  (let [conn       (common-db/create-conn)
        handler    (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                        (test-asset-store) *secure-store* (disabled-mailer))
        member (new-session! conn "member-uid" :member)
        result     (request! handler :patch "/api/v1/users/member-uid"
                             {:session member :body-params {:displayName "  "}})]
    (is (= 400 (:status result)))
    (is (= "urn:athens:problem:invalid-display-name" (get-in result [:body :type])))))


(deftest changing-the-graph
  (let [conn    (common-db/create-conn)
        handler (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                     (test-asset-store) *secure-store* (disabled-mailer))
        token   (new-token! conn "member-uid" :member)
        send!   #(request! handler :post "/api/v1/ops" {:token token :body-params %})
        read    #(:body (request! handler :get %  {:token token}))]
    (testing "has an operation for all that can be done, but for files, which are uploaded"
      (is (= (into #{} (map #(subs (str %) 1)) (rest graph-schema/atomic-op-types))
             (conj (set (map :type every-op)) "asset/create"))))
    (testing "makes many changes as one"
      (is (= 200 (:status (send! {:ops every-op}))))
      (let [page   (read "/api/v1/pages/A")
            blocks (:data (:body (request! handler :get "/api/v1/blocks" {:token token :query-params {"near" "A"}})))
            one    (first blocks)]
        (is (= ["[[Renamed]]" false (:uid page)] ((juxt :string :open :parent) one)))
        (is (= #{["two" nil] ["Due"]} (into #{} (map (fn [{:keys [uid property]}] (if property [property] [uid property])))
                                            (filter #(= (:uid one) (:parent %)) blocks))))
        (is (= ["A" "Renamed"] (sort (filter #{"A" "B" "C" "D" "Renamed"} (map :title (:data (read "/api/v1/pages")))))))))
    (testing "makes all of them or none"
      (let [result (send! (ops {:type "page/new" :title "Not made"} {:type "block/save" :uid "no such block" :string "x"}))]
        (is (= 409 (:status result)))
        (is (= "urn:athens:problem:conflict" (get-in result [:body :type]))))
      (is (= 404 (:status (request! handler :get "/api/v1/pages/Not%20made" {:token token})))))
    (testing "says what is wrong when it makes none"
      (is (= "Property has no page yet: Cost"
             (get-in (send! (ops {:type "block/new" :uid "cost" :position {:title "A" :property "Cost"}})) [:body :detail]))))
    (testing "makes a change once that is sent twice with the same id"
      (let [change (assoc (ops {:type "block/new" :uid "once" :position {:title "A" :relation "last"}}) :id (random-uuid))
            again  [(send! change) (send! change)]]
        (is (= [200 200] (map :status again)))
        (is (apply = (map :body again)))
        (is (= (:id change) (get-in (first again) [:body :id])))))))


(defn- reference
  "The reference that is published, as clients read it."
  []
  (:body ((api-v1/make-handler {:conn (common-db/create-conn)} nil in-memory-config
                               (test-asset-store) *secure-store* (disabled-mailer))
          {:request-method :get :uri "/api/v1/openapi.json" :headers {}})))


(defn- parts
  "Every map in the reference, each with where it is."
  [document]
  (tree-seq (comp coll? second)
            (fn [[path x]] (if (map? x) (for [[k v] x] [(conj path k) v]) (map-indexed (fn [i v] [(conj path i) v]) x)))
            [[] document]))


(deftest the-reference-keeps-its-rules
  (let [document   (reference)
        operations (for [[uri methods] (:paths document)
                         [method operation] methods]
                     [(str (name method) " " uri) operation])
        resolved   (fn [{:keys [$ref] :as schema}]
                     (if $ref (get-in document [:components :schemas (last (string/split $ref #"/"))]) schema))
        bodies     (fn [operation from]
                     (for [[status response] (:responses operation)
                           :when (<= from (parse-long (name (str status))) (+ from 99))
                           [_ {:keys [schema]}] (:content response)]
                       (resolved schema)))]
    (is (< 20 (count operations)))
    (testing "every operation has a name of its own, a group and a summary"
      (is (apply distinct? (map (comp :operationId second) operations)))
      (doseq [[route {:keys [operationId tags summary]}] operations]
        (is (and operationId (= 1 (count tags)) summary) route)))
    (testing "names have no dash, namespace or question mark, also among those that are required"
      (doseq [[path x] (parts document)
              :when (and (map? x) (map? (:properties x)))
              k (concat (keys (:properties x)) (:required x))]
        (is (re-matches #"[a-z][A-Za-z0-9]*" (if (keyword? k) (subs (str k) 1) (str k))) [path k])))
    (testing "every list that is read has the one form, and is asked for with a limit and a cursor"
      (let [lists (for [[route operation] operations
                        :when (string/starts-with? route "get ")
                        schema (bodies operation 200)
                        :let [arrays (for [[k v] (:properties schema) :when (= "array" (:type v))] k)]
                        :when (seq arrays)]
                    [route operation schema arrays])]
        (is (= 15 (count lists)))
        (doseq [[route operation schema arrays] lists]
          (is (= [:data] arrays) route)
          (is (= #{:data :meta} (set (keys (:properties schema)))) route)
          (is (set/subset? #{"limit" "cursor"} (into #{} (comp (filter #(= "query" (:in %))) (map (comp name :name))) (:parameters operation))) route))))
    (testing "every error has the one form"
      (doseq [[route operation] operations
              schema (concat (bodies operation 400) (bodies operation 500))]
        (is (every? (set (keys (:properties schema))) [:type :title :status :detail]) route)))
    (testing "the copy in the repository is this one: `yarn api:reference` writes it"
      (is (= (slurp "docs/openapi.json")
             (reference/text (api-v1/make-handler nil nil {:config {}} nil nil nil)))))))


(deftest a-request-of-another-form-is-a-problem
  (let [conn    (common-db/create-conn)
        handler (api-v1/make-handler {:conn conn} nil in-memory-config (test-asset-store) *secure-store* (disabled-mailer))
        result  (request! handler :post "/api/v1/auth/login" {:body-params {:email "ann@example.com" :password 7}})]
    (is (= 400 (:status result)))
    (is (= "urn:athens:problem:validation-failed" (get-in result [:body :type])))
    (testing "that says which field it is, and does not repeat what was sent"
      (is (= [:password] (keys (get-in result [:body :errors])))))))


(deftest saving-a-block-that-someone-else-changed
  (let [conn    (common-db/create-conn)
        handler (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                     (test-asset-store) *secure-store* (disabled-mailer))
        token   (new-token! conn "ann" :member)
        send!   (fn [& changes] (request! handler :post "/api/v1/ops" {:token token :body-params (apply ops changes)}))
        text    #(:block/string (d/entity @conn [:block/uid "a"]))]
    (send! {:type "page/new" :title "Plan"} {:type "block/new" :uid "a" :position {:title "Plan" :relation "first"}})
    (is (= 200 (:status (send! {:type "block/save" :uid "a" :string "one" :was ""}))))
    (is (= 200 (:status (send! {:type "block/save" :uid "a" :string "two" :was "one"}))))
    (let [{:keys [status body]} (send! {:type "block/save" :uid "a" :string "see [[Other]]" :was "one"})]
      (is (= 409 status))
      (is (= "The block has another text now." (:detail body))))
    (is (= "two" (text)))
    (testing "nothing that came with it is made"
      (is (nil? (common-db/e-by-av @conn :node/title "Other"))))
    (testing "it is the text before the request, whatever the request does first"
      (is (= 200 (:status (send! {:type "block/save" :uid "a" :string "half" :was "two"}
                                 {:type "block/save" :uid "a" :string "two" :was "two"})))))
    (testing "the same request again is answered as before"
      (let [again #(request! handler :post "/api/v1/ops"
                             {:token token :body-params (assoc (ops {:type "block/save" :uid "a" :string "2" :was "two"})
                                                               :id #uuid "0b9f6a5e-5f0a-4c39-9d39-6d5d7a0f6a01")})
            first (again)]
        (is (= 200 (:status first)))
        (is (= (:body first) (:body (again))))
        (is (= "2" (text)))))
    (testing "a large text can be guarded, and one that is too large is said to be that"
      (let [large (string/join (repeat 600000 "x"))]
        (is (= 200 (:status (send! {:type "block/save" :uid "a" :string large :was "2"}))))
        (is (= 200 (:status (send! {:type "block/save" :uid "a" :string (str large "y") :was large}))))
        (is (= 413 (:status (send! {:type "block/save" :uid "a" :string (str large large)}))))))
    (testing "without `was` it is saved whatever is there"
      (is (= 200 (:status (send! {:type "block/save" :uid "a" :string "three"}))))
      (is (= "three" (text))))))


(deftest finding-pages-by-title
  (let [conn    (common-db/create-conn)
        handler (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) in-memory-config
                                     (test-asset-store) *secure-store* (disabled-mailer))
        token   (new-token! conn "ann" :member)
        find!   (fn [query] (:body (request! handler :get "/api/v1/pages" {:token token :query-params query})))
        titles  #(map :title (:data %))]
    (request! handler :post "/api/v1/ops"
              {:token token :body-params (apply ops (for [title ["Bus" "Cat" "Red bus" "The BUS stop"]] {:type "page/new" :title title}))})
    (is (= ["Bus" "Red bus" "The BUS stop"] (titles (find! {"text" "bUs"}))))
    (is (= [] (titles (find! {"text" "train"}))))
    (testing "in parts"
      (let [{{cursor :nextCursor} :meta :as part} (find! {"text" "bus" "limit" "2"})]
        (is (= ["Bus" "Red bus"] (titles part)))
        (is (= ["The BUS stop"] (titles (find! {"text" "bus" "limit" "2" "cursor" cursor}))))
        (testing "that are of this search only"
          (is (= [:validation-failed] [(-> (find! {"text" "cat" "limit" "2" "cursor" cursor}) :type (string/split #":") last keyword)])))))
    (testing "around a page"
      (request! handler :post "/api/v1/ops"
                {:token token :body-params (ops {:type "block/new" :uid "a" :position {:title "Cat" :relation "first"}}
                                                {:type "block/save" :uid "a" :string "[[Red bus]]"})})
      (is (= ["Red bus"] (titles (find! {"text" "bus" "near" "Cat"})))))
    (testing "with the most links first, also in parts"
      (request! handler :post "/api/v1/ops"
                {:token token :body-params (ops {:type "block/new" :uid "b" :position {:title "Cat" :relation "first"}}
                                                {:type "block/save" :uid "b" :string "[[The BUS stop]] and [[Cat]]"}
                                                {:type "block/new" :uid "c" :position {:title "Cat" :relation "first"}}
                                                {:type "block/save" :uid "c" :string "[[The BUS stop]]"})})
      (let [parts (iterate #(find! {"order" "links" "limit" "1" "cursor" (get-in % [:meta :nextCursor])})
                           (find! {"order" "links" "limit" "1"}))]
        (is (= ["The BUS stop" "Cat" "Red bus" "Bus"] (mapcat titles (take 4 parts))))
        (is (= ["The BUS stop" "Red bus" "Bus"] (titles (find! {"order" "links" "text" "bus"}))))
        (is (= [:validation-failed] [(-> (find! {"cursor" (get-in (first parts) [:meta :nextCursor])}) :type (string/split #":") last keyword)]))))))
