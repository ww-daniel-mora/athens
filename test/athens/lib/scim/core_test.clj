(ns athens.lib.scim.core-test
  (:require
    [athens.lib.scim.core :as scim]
    [clojure.data.json    :as json]
    [clojure.string       :as str]
    [clojure.test         :refer [deftest is testing]])
  (:import
    (java.io
      ByteArrayInputStream)
    (java.net
      URLEncoder)))


(def ^:private user "urn:ietf:params:scim:schemas:core:2.0:User")
(def ^:private enterprise-user "urn:ietf:params:scim:schemas:extension:enterprise:2.0:User")
(def ^:private group "urn:ietf:params:scim:schemas:core:2.0:Group")


(defn- ask
  "What the handler answers, with its `:body` read. `method` is a keyword, `path` what comes
  after /scim/v2, and `body` a map, a text or nil."
  ([handler method path]
   (ask handler method path nil))
  ([handler method path body]
   (ask handler method path body "Bearer the-token"))
  ([handler method path body authorization]
   (let [[uri query] (str/split path #"\?" 2)
         answer      (handler {:request-method method
                               :scheme         :https
                               :uri            (str "/scim/v2" uri)
                               :query-string   query
                               :headers        (cond-> {"host" "athens.example.com" "content-type" "application/scim+json"}
                                                 authorization (assoc "authorization" authorization))
                               :body           (some-> (if (map? body) (json/write-str body) body)
                                                       ^String (identity) (.getBytes "UTF-8") ByteArrayInputStream.)})]
     (update answer :body #(some-> % not-empty json/read-str)))))


(defn- having
  "The end of an address that asks for those of which this filter is true."
  [filter]
  (str "?filter=" (URLEncoder/encode ^String filter "UTF-8")))


(defn- patch
  "The body of a change that has these operations."
  [& operations]
  {:schemas ["urn:ietf:params:scim:api:messages:2.0:PatchOp"] :Operations operations})


(def ^:private made "2026-01-02T03:04:05.000Z")
(def ^:private changed "2026-02-03T04:05:06.000Z")


(defn- kept
  "The functions of `scim/handler` for things that are kept in an atom."
  [things]
  {:all      #(sort-by :id (vals @things))
   :one      #(get @things %)
   :add!     (fn [thing]
               (let [id (str "id-" (inc (count @things)))]
                 (get (swap! things assoc id (assoc thing :id id :created-at made :updated-at made)) id)))
   :replace! (fn [{:keys [id] :as thing}]
               (when (get @things id)
                 (get (swap! things assoc id (assoc thing :created-at made :updated-at changed)) id)))
   :remove!  (fn [id]
               (when (get @things id)
                 (swap! things dissoc id)
                 true))})


(def ^:private ada
  {:id "ada" :external-id "x-ada" :user-name "ada@example.com" :email "ada@work.example.com" :display-name "Ada L."
   :formatted-name "Dr. Ada Lovelace" :given-name "Ada" :family-name "Lovelace" :active? true :created-at made :updated-at changed})


(def ^:private bob
  {:id "bob" :external-id nil :user-name "bob" :email nil :display-name nil
   :formatted-name nil :given-name nil :family-name nil :active? false :created-at made :updated-at made})


(defn- with-people
  "Calls `f` with a handler that knows Ada and Bob and the group `staff` with Ada, and with
  the atoms of the people and the groups."
  [f]
  (let [people (atom {"ada" ada "bob" bob})
        groups (atom {"staff" {:id "staff" :external-id "x-staff" :name "Staff" :member-ids ["ada"] :created-at made :updated-at made}})]
    (f (scim/handler "the-token" (kept people) (kept groups)) people groups)))


(defn- ids
  [answer]
  (mapv #(get % "id") (get-in answer [:body "Resources"])))


(deftest which-requests-are-answered
  (with-people
    (fn [handler people _]
      (testing "only those below the path"
        (is (= "/scim/v2" scim/path))
        (doseq [uri ["/" "/scim" "/scim/v1/Users" "/scim/v22" "/api/v1/users"]]
          (is (nil? (handler {:request-method :get :uri uri :scheme :https :headers {}})) uri)))
      (testing "only with the token"
        (doseq [wrong [nil "" "Bearer" "Bearer " "Bearer the-toke" "Bearer the-token2" "Basic the-token" "the-token"]
                [method path] [[:get "/Users"] [:get "/ServiceProviderConfig"] [:delete "/Users/ada"] [:get "/Nothing"]]]
          (let [{:keys [status body]} (ask handler method path nil wrong)]
            (is (= [401 "401"] [status (get body "status")]) (pr-str wrong method path))))
        (is (contains? @people "ada"))
        (is (= 200 (:status (ask handler :get "/Users" nil "bearer the-token")))))
      (testing "not those that SCIM does not have"
        (is (= 405 (:status (ask handler :options "/Users"))))
        (is (= 404 (:status (ask handler :get "/Nothing"))))
        (is (= 501 (:status (ask handler :post "/Bulk" {}))))))))


(deftest what-the-program-can-do
  (with-people
    (fn [handler _ _]
      (testing "is said in the way of the standard"
        (let [{:keys [status headers body]} (ask handler :get "/ServiceProviderConfig")]
          (is (= [200 "application/scim+json; charset=utf-8"] [status (get headers "Content-Type")]))
          (is (= [true true false false] (map #(get-in body [% "supported"]) ["patch" "filter" "bulk" "changePassword"])))))
      (testing "names only the attributes that are read"
        (is (= #{"id" "externalId" "userName" "name" "displayName" "active" "emails"}
               (set (map #(get % "name") (get-in (ask handler :get (str "/Schemas/" user)) [:body "attributes"])))))))))


(deftest reading-a-person
  (with-people
    (fn [handler _ _]
      (testing "gives all that is known, with the address of the person"
        (let [{:keys [status body]} (ask handler :get "/Users/ada")]
          (is (= 200 status))
          (is (= {"id" "ada" "externalId" "x-ada" "userName" "ada@example.com" "displayName" "Ada L." "active" true
                  "name" {"formatted" "Dr. Ada Lovelace" "givenName" "Ada" "familyName" "Lovelace"}
                  "emails" [{"value" "ada@work.example.com" "type" "work" "primary" true}]
                  "schemas" [user]
                  "meta" {"resourceType" "User" "created" made "lastModified" changed
                          "location" "https://athens.example.com/scim/v2/Users/ada"}}
                 body))))
      (testing "leaves out what is not known"
        (is (= #{"id" "userName" "active" "schemas" "meta"} (set (keys (:body (ask handler :get "/Users/bob")))))))
      (testing "is refused when there is none"
        (is (= 404 (:status (ask handler :get "/Users/eve"))))))))


(deftest finding-people
  (with-people
    (fn [handler _ _]
      (is (= ["ada" "bob"] (ids (ask handler :get "/Users"))))
      (testing "by what a directory looks for"
        (doseq [filter ["userName eq \"ada@example.com\"" "userName eq \"ADA@example.com\"" "externalId eq \"x-ada\""
                        "emails[type eq \"work\"].value eq \"ada@work.example.com\"" "active eq true"]]
          (is (= ["ada"] (ids (ask handler :get (str "/Users" (having filter))))) filter)))
      (testing "is empty when nobody fits"
        (let [{:keys [status body]} (ask handler :get (str "/Users" (having "userName eq \"eve\"")))]
          (is (= [200 0] [status (get body "totalResults")]))))
      (testing "goes page by page"
        (let [page (ask handler :get "/Users?startIndex=2&count=1")]
          (is (= [["bob"] 2 2] [(ids page) (get-in page [:body "totalResults"]) (get-in page [:body "startIndex"])])))))))


(deftest a-page-has-200-at-most
  (let [people  (atom (into {} (for [n (range 201)] [(str n) (assoc bob :id (str n) :user-name (str "u" n))])))
        answer  (ask (scim/handler "the-token" (kept people) (kept (atom {}))) :get "/Users?count=1000")]
    (is (= [200 201] [(count (ids answer)) (get-in answer [:body "totalResults"])]))))


(deftest adding-a-person
  (with-people
    (fn [handler people _]
      (testing "takes what Okta sends"
        (let [{:keys [status body]} (ask handler :post "/Users"
                                         {:schemas [user] :userName "cy@example.com" :externalId "00u1" :active true
                                          :name {:givenName "Cy" :familyName "Young"} :displayName "Cy Young" :locale "en-US"
                                          :emails [{:primary true :value "cy@work.example.com" :type "work"}] :groups [] :password "secret"})]
          (is (= [201 "id-3"] [status (get body "id")]))
          (is (= {:id "id-3" :external-id "00u1" :user-name "cy@example.com" :email "cy@work.example.com" :display-name "Cy Young"
                  :formatted-name nil :given-name "Cy" :family-name "Young" :active? true :created-at made :updated-at made}
                 (@people "id-3")))))
      (testing "takes what Entra sends"
        (ask handler :post "/Users" {:schemas [user enterprise-user] :userName "di@example.com" :externalId "di" :active true
                                     :meta {:resourceType "User"} :name {:formatted "Di Doe"} :roles []
                                     (keyword enterprise-user) {:department "Sales"}})
        (is (= ["di@example.com" "Di Doe" nil true] ((juxt :user-name :formatted-name :email :active?) (@people "id-4")))))
      (testing "counts someone as active unless the directory says otherwise"
        (ask handler :post "/Users" {:schemas [user] :userName "e"})
        (ask handler :post "/Users" {:schemas [user] :userName "f" :active false})
        (is (= [true false] (map #(:active? (@people %)) ["id-5" "id-6"]))))
      (testing "takes the primary address, else the one for work, else the first"
        (doseq [[emails email] [[[{:value "a@x"} {:value "b@x" :type "work"} {:value "c@x" :primary true}] "c@x"]
                                [[{:value "a@x" :type "home"} {:value "b@x" :type "work"}] "b@x"]
                                [[{:value "a@x" :type "home"} {:value "b@x" :type "other"}] "a@x"]
                                [[] nil]]]
          (let [id (get-in (ask handler :post "/Users" {:schemas [user] :userName "g" :emails emails}) [:body "id"])]
            (is (= email (:email (@people id))) (pr-str emails)))))
      (testing "is refused when it cannot be read, or has no user name"
        (let [before @people]
          (doseq [body ["{" "" "[]" {} {:schemas [user]} {:schemas [user] :userName ""}]]
            (is (= 400 (:status (ask handler :post "/Users" body))) (pr-str body)))
          (is (= before @people)))))))


(deftest changing-a-person
  (with-people
    (fn [handler people _]
      (let [after (fn [& operations]
                    (swap! people assoc "ada" ada)
                    (is (= 200 (:status (ask handler :patch "/Users/ada" (apply patch operations)))) (pr-str operations))
                    (dissoc (@people "ada") :created-at :updated-at))
            ada   (dissoc ada :created-at :updated-at)]
        (testing "as Okta does it"
          (is (= (assoc ada :active? false) (after {:op "replace" :value {:active false}}))))
        (testing "as Entra does it"
          (is (= (assoc ada :active? false) (after {:op "Replace" :path "active" :value "False"})))
          (is (= (assoc ada :email "new@example.com") (after {:op "Replace" :path "emails[type eq \"work\"].value" :value "new@example.com"})))
          (is (= (assoc ada :display-name "Ada K." :family-name "King")
                 (after {:op "Add" :path "displayName" :value "Ada K."} {:op "Replace" :path "name.familyName" :value "King"})))
          (is (= (assoc ada :given-name "Augusta" :user-name "augusta")
                 (after {:op "Replace" :value {"name.givenName" "Augusta" "userName" "augusta"}}))))
        (testing "leaves out what is not read, and does the rest"
          (is (= (assoc ada :display-name "Ada K.")
                 (after {:op "Add" :path "title" :value "Countess"}
                        {:op "Add" :path (str enterprise-user ":department") :value "Sales"}
                        {:op "Add" :path "addresses[type eq \"work\"].country" :value "UK"}
                        {:op "Replace" :path "displayName" :value "Ada K."}))))
        (testing "takes an address, also when there was none"
          (swap! people assoc-in ["bob" :email] nil)
          (is (= 200 (:status (ask handler :patch "/Users/bob" (patch {:op "Add" :path "emails[type eq \"work\"].value" :value "bob@work.example.com"})))))
          (is (= "bob@work.example.com" (:email (@people "bob")))))
        (testing "takes a text away"
          (doseq [blank ["" "  "]]
            (is (= (assoc ada :display-name nil) (after {:op "replace" :path "displayName" :value blank})) (pr-str blank)))
          (is (= (assoc ada :display-name nil) (after {:op "remove" :path "displayName"})))
          (testing "also when it is not there"
            (is (= (assoc ada :display-name nil) (after {:op "remove" :path "displayName"} {:op "remove" :path "displayName"}))))))
      (testing "as a whole, where what is missing is gone"
        (is (= 200 (:status (ask handler :put "/Users/ada" {:schemas [user] :id "ada" :userName "countess" :active true}))))
        (is (= (assoc bob :id "ada" :user-name "countess" :active? true :updated-at changed) (@people "ada"))))
      (testing "is refused when there is none"
        (is (= 404 (:status (ask handler :put "/Users/eve" {:schemas [user] :userName "eve"}))))
        (is (= 404 (:status (ask handler :patch "/Users/eve" (patch {:op "replace" :value {:active false}})))))))))


(deftest removing
  (with-people
    (fn [handler people groups]
      (is (= [204 nil] ((juxt :status :body) (ask handler :delete "/Users/ada"))))
      (is (= ["bob"] (keys @people)))
      (is (= 404 (:status (ask handler :delete "/Users/ada"))))
      (is (= 204 (:status (ask handler :delete "/Groups/staff"))))
      (is (= {} @groups))
      (is (= 404 (:status (ask handler :delete "/Groups/staff")))))))


(deftest groups
  (with-people
    (fn [handler _ groups]
      (testing "are read with their people"
        (is (= {"id" "staff" "externalId" "x-staff" "displayName" "Staff" "schemas" [group]
                "members" [{"value" "ada" "type" "User" "$ref" "https://athens.example.com/scim/v2/Users/ada"}]
                "meta" {"resourceType" "Group" "created" made "lastModified" made
                        "location" "https://athens.example.com/scim/v2/Groups/staff"}}
               (:body (ask handler :get "/Groups/staff")))))
      (testing "are found by name, without their people when those are not wanted"
        (let [answer (ask handler :get (str "/Groups" (having "displayName eq \"Staff\"") "&excludedAttributes=members"))]
          (is (= ["staff"] (ids answer)))
          (is (not (contains? (first (get-in answer [:body "Resources"])) "members")))))
      (testing "are added, with each person once"
        (is (= 201 (:status (ask handler :post "/Groups" {:schemas [group] :displayName "Board" :externalId "x-board"
                                                          :members [{:value "bob" :display "Bob"} {:value "ada"} {:value "bob"}]}))))
        (is (= {:id "id-2" :external-id "x-board" :name "Board" :member-ids ["bob" "ada"]}
               (dissoc (@groups "id-2") :created-at :updated-at))))
      (let [after (fn [& operations]
                    (is (= 200 (:status (ask handler :patch "/Groups/staff" (apply patch operations)))) (pr-str operations))
                    ((juxt :name (comp set :member-ids)) (@groups "staff")))]
        (testing "get and lose people, in each way that directories write it"
          (is (= ["Staff" #{"ada" "bob"}] (after {:op "Add" :path "members" :value [{:value "bob"}]})))
          (is (= ["Staff" #{"bob"}] (after {:op "Remove" :path "members" :value [{:value "ada"}]})))
          (is (= ["Staff" #{"ada"}] (after {:op "add" :path "members" :value [{:value "ada"}]}
                                           {:op "remove" :path "members[value eq \"bob\"]"})))
          (is (= ["Staff" #{"bob"}] (after {:op "replace" :path "members" :value [{:value "bob"}]})))
          (is (= ["Staff" #{}] (after {:op "remove" :path "members"}))))
        (testing "can lose someone who is not in them"
          (is (= ["Staff" #{"bob"}] (after {:op "add" :path "members" :value [{:value "bob"}]}
                                           {:op "remove" :path "members[value eq \"ada\"]"}
                                           {:op "Remove" :path "members" :value [{:value "ada"}]})))
          (is (= ["Staff" #{}] (after {:op "remove" :path "members"} {:op "remove" :path "members[value eq \"ada\"]"}))))
        (testing "get another name"
          (is (= ["Crew" #{}] (after {:op "replace" :value {:id "staff" :displayName "Crew"}}))))))))


(deftest what-the-functions-refuse
  (let [throwing (fn [ex]
                   (let [functions (assoc (kept (atom {"ada" ada})) :add! (fn [_] (throw ex)) :replace! (fn [_] (throw ex)) :remove! (fn [_] (throw ex)))]
                     (scim/handler "the-token" functions functions)))
        requests [[:post "/Users" {:schemas [user] :userName "ada"}]
                  [:put "/Users/ada" {:schemas [user] :userName "ada"}]
                  [:patch "/Users/ada" (patch {:op "replace" :value {:active false}})]
                  [:delete "/Users/ada" nil]]]
    (doseq [[method path body] requests]
      (testing "is told to the directory"
        (doseq [[kind status type] [[:taken 409 "uniqueness"] [:invalid 400 "invalidValue"]]]
          (let [answer (ask (throwing (ex-info "Somebody has this name." {:scim/refused kind})) method path body)]
            (is (= [status type "Somebody has this name."]
                   [(:status answer) (get-in answer [:body "scimType"]) (get-in answer [:body "detail"])])
                (pr-str method kind)))))
      (testing "is thrown when it is no refusal"
        (doseq [ex [(ex-info "The disk is full." {}) (IllegalStateException. "The disk is full.")]]
          (is (identical? ex (try (ask (throwing ex) method path body) (catch Exception thrown thrown))) (pr-str method (class ex))))))))


(deftest one-change-at-a-time
  (testing "so that none is lost when many come for one group at once"
    (let [groups  (atom {"g" {:id "g" :external-id nil :name "G" :member-ids [] :created-at made :updated-at made}})
          slow    (update (kept groups) :one (fn [one] (fn [id] (let [found (one id)] (Thread/sleep 5) found))))
          handler (scim/handler "the-token" (kept (atom {})) slow)
          wanted  (map #(str "p" %) (range 20))]
      (run! deref (mapv #(future (ask handler :patch "/Groups/g" (patch {:op "add" :path "members" :value [{:value %}]}))) wanted))
      (is (= (set wanted) (set (:member-ids (@groups "g"))))))))


(deftest the-address-in-an-answer
  (testing "is the one that the directory used"
    (with-people
      (fn [handler _ _]
        (let [answer (handler {:request-method :get :uri "/scim/v2/Users/ada" :scheme :http
                               :headers {"host" "localhost:3010" "authorization" "Bearer the-token"}})]
          (is (str/includes? (:body answer) "http://localhost:3010/scim/v2/Users/ada")))))))
