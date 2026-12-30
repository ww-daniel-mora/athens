(ns athens.features.session.core-test
  "What the browser knows of who is here. Uses only the public functions."
  (:require
    [athens.features.session.core :as session]
    [cljs.test                    :refer-macros [deftest is testing]]
    [day8.re-frame.test           :refer [run-test-sync]]
    [re-frame.core                :as rf]
    [re-frame.db                  :as rf-db]
    [reagent.core                 :as r]))


(def ^:private services
  [:single-sign-on :groups :directory :sign-up :email :dictation :search-by-meaning :text-cleanup :page-suggestions :ask])


(def ^:private ada
  {:user/uid "u-ada9" :user/display-name "Ada Lovelace" :user/role :admin})


(def ^:private grace
  {:user/uid "u-grace" :user/display-name "grace" :user/role :member})


(def ^:private answer-as-sent
  {:user                    {:uid "u-ada9" :displayName "Ada Lovelace" :email "ada@athens.test"
                             :role "admin" :status "active" :authMethod "password"}
   :instanceFeatures        {:comments true :coverPhoto true :queries false}
   :oidcEnabled             true
   :groupsEnabled           true
   :directoryEnabled        true
   :signUpEnabled           true
   :smtpEnabled             true
   :transcriptionEnabled    true
   :searchByMeaningEnabled  true
   :textCleanupEnabled      true
   :pageSuggestionsEnabled  true
   :ask                     {:model "Small" :host "models.test"}})


;; The answer as the code gets it, with each service apart from the others.
(def ^:private answer-fields
  {:single-sign-on    :oidc-enabled
   :groups            :groups-enabled
   :directory         :directory-enabled
   :sign-up           :sign-up-enabled
   :email             :smtp-enabled
   :dictation         :transcription-enabled
   :search-by-meaning :search-by-meaning-enabled
   :text-cleanup      :text-cleanup-enabled
   :page-suggestions  :page-suggestions-enabled
   :ask               :ask})


(defn- offered
  [db]
  (filterv #(session/can? db %) services))


(defn- follow
  "Runs `changes!` one by one and returns each answer that a view got from `ask`."
  [ask changes!]
  (let [answers (atom [])
        view    (r/track! #(swap! answers conj (ask)))]
    (r/flush)
    (doseq [change! changes!]
      (change!)
      (r/flush))
    (r/dispose! view)
    @answers))


(defn- change!
  [f & args]
  #(apply swap! rf-db/app-db f args))


(deftest what-the-server-sends
  (testing "is read as an account"
    (is (= {:user/uid "u-ada9" :user/display-name "Ada Lovelace" :user/email "ada@athens.test"
            :user/role :admin :user/status :active :user/auth-method :password}
           (session/read-account (:user answer-as-sent)))))
  (testing "is read as an answer to who is signed in"
    (let [db (session/signed-in {} (session/read-answer answer-as-sent))]
      (is (= (session/read-account (:user answer-as-sent)) (session/me db)))
      (is (= {:comments true :cover-photo true :queries false} (session/parts db)))
      (is (= services (offered db))))))


(deftest before-the-server-said
  (run-test-sync
    (reset! rf-db/app-db {})
    (testing "the status is checking"
      (is (= :checking (session/status))))
    (testing "nobody is signed in, and nobody is an admin"
      (is (nil? (session/me)))
      (is (nil? (session/me {})))
      (is (false? (session/admin?))))
    (testing "there is no service"
      (is (false? (session/can? :email)))
      (is (= [] (offered {}))))
    (testing "there are no parts"
      (is (nil? (session/parts)))
      (is (nil? (session/parts {}))))))


(deftest signing-in
  (testing "gives the account, the parts and the status, and leaves the rest alone"
    (run-test-sync
      (reset! rf-db/app-db (session/signed-in {:something "else"} {:user ada :instance-features {:queries true}}))
      (is (= :signed-in (session/status)))
      (is (= ada (session/me) (session/me @rf-db/app-db)))
      (is (= {:queries true} (session/parts) (session/parts @rf-db/app-db)))
      (is (true? (session/admin?)))
      (is (= "else" (:something @rf-db/app-db)))))
  (testing "makes no admin of a member"
    (run-test-sync
      (reset! rf-db/app-db (session/signed-in {} {:user grace}))
      (is (false? (session/admin?)))))
  (testing "has each service that the answer has, and no other"
    (run-test-sync
      (doseq [[service field] answer-fields]
        (reset! rf-db/app-db (session/signed-in {} {field true}))
        (is (= [service] (offered @rf-db/app-db)))
        (is (true? (session/can? service)))
        (is (false? (session/can? :no-service))))))
  (testing "replaces what the server said before"
    (let [db (-> {}
                 (session/signed-in {:user ada :instance-features {:queries true} :smtp-enabled true :transcription-enabled true})
                 (session/signed-in {:user grace}))]
      (is (= grace (session/me db)))
      (is (nil? (session/parts db)))
      (is (= [] (offered db))))))


(def ^:private here
  (session/signed-in {:something "else"}
                     {:user ada :instance-features {:comments true} :oidc-enabled true :transcription-enabled true}))


(defn- seen
  "What a browser with the app state `db` knows."
  [db]
  (reset! rf-db/app-db db)
  (rf/clear-subscription-cache!)
  {:status (session/status)
   :me     (session/me)
   :admin? (session/admin?)
   :parts  (session/parts)
   :can    (offered db)
   :other  (:something db)})


(deftest who-answers-questions
  (run-test-sync
    (reset! rf-db/app-db {})
    (rf/clear-subscription-cache!)
    (testing "is nobody before the server names a model, and a view follows"
      (is (= [nil {:model "Small" :host "models.test"} nil]
             (follow session/who-answers
                     [(change! session/signed-in (session/read-answer answer-as-sent))
                      (change! assoc :unrelated 6)
                      (change! session/signed-in {:user ada})]))))))


(deftest being-signed-out
  (run-test-sync
    (testing "as the server says at the start takes its word on single sign-on and email"
      (is (= {:status :signed-out :me ada :admin? true :parts {:comments true}
              :can    [:email :dictation] :other "else"}
             (seen (session/signed-out here {:smtp-enabled true}))))
      (is (= [:single-sign-on :dictation]
             (offered (session/signed-out here {:oidc-enabled true})))))
    (testing "because the session ended keeps the account and the services"
      (is (= {:status :signed-out :me ada :admin? true :parts {:comments true}
              :can    [:single-sign-on :dictation] :other "else"}
             (seen (session/ended here)))))
    (testing "after logging out leaves no account"
      (is (= {:status :signed-out :me nil :admin? false :parts {:comments true}
              :can    [:single-sign-on :dictation] :other "else"}
             (seen (session/logged-out here)))))))


(deftest changes
  (run-test-sync
    (testing "to the account change the account only"
      (is (= (assoc (seen here) :me grace :admin? false)
             (seen (session/account-changed here grace)))))
    (testing "to the parts change the parts only, and replace them all"
      (is (= (assoc (seen here) :parts {:queries true})
             (seen (session/parts-changed here {:queries true})))))))


(deftest a-view-follows
  (run-test-sync
    (reset! rf-db/app-db {})
    (rf/clear-subscription-cache!)
    (testing "the status, and stays still when something else changes"
      (is (= [:checking :signed-in :signed-out]
             (follow session/status
                     [(change! assoc :unrelated 1)
                      (change! session/signed-in {:user ada})
                      (change! assoc :unrelated 2)
                      (change! session/logged-out)]))))
    (testing "the account"
      (is (= [nil ada grace nil]
             (follow session/me
                     [(change! session/account-changed ada)
                      (change! assoc :unrelated 3)
                      (change! session/account-changed grace)
                      (change! session/logged-out)]))))
    (testing "whether that is an admin"
      (is (= [false true false]
             (follow session/admin?
                     [(change! session/account-changed ada)
                      (change! assoc :unrelated 4)
                      (change! session/account-changed grace)]))))
    (testing "a service"
      (is (= [false true false]
             (follow #(session/can? :email)
                     [(change! session/signed-in {:smtp-enabled true})
                      (change! assoc :unrelated 5)
                      (change! session/signed-out {})]))))
    (testing "the parts"
      (is (= [nil {:queries true} {:queries false}]
             (follow session/parts
                     [(change! session/parts-changed {:queries true})
                      (change! assoc :unrelated 6)
                      (change! session/parts-changed {:queries false})]))))))
