(ns athens.features.server-setup.core-test
  (:require
    [athens.features.server-setup.core            :as server-setup]
    [athens.self-hosted.secure-store-test-helpers :as helpers]
    [clojure.test                                 :refer [deftest is testing]])
  (:import
    (clojure.lang
      ExceptionInfo)))


(def ^:private configured
  {:language-model {:address "http://a/v1" :model "small" :key "key of a" :text-cleanup true :ask false}
   :email          {:address "smtp://a:25" :sender "a@example.com" :username "a" :password "password of a"}})


(defn- with-admin
  "Calls `(f store change!)`, where `change!` changes a setup as an admin."
  [f]
  (helpers/with-store
    (fn [store]
      (let [uid (:user/uid (helpers/bootstrap-admin! store))]
        (f store #(server-setup/change! store uid configured %))))))


(deftest changing-the-setup
  (with-admin
    (fn [store change!]
      (testing "starts with no change"
        (is (= {} (server-setup/changes store))))
      (testing "keeps what is named, and answers with all changes"
        (is (= {:language-model {:model "big" :ask true}} (change! {:language-model {:model "big" :ask true}})))
        (is (= {:language-model {:model "big" :ask true :text-cleanup false} :transcription {:model "ears"}}
               (change! {:language-model {:text-cleanup false} :transcription {:model "ears"}})))
        (is (= {:language-model {:model "big" :ask true :text-cleanup false} :transcription {:model "ears"}}
               (server-setup/changes store))))
      (testing "replaces an earlier change"
        (is (= "bigger" (get-in (change! {:language-model {:model "bigger"}}) [:language-model :model]))))
      (testing "takes a change back with nil, and with the value of the configuration"
        (is (= {:language-model {:ask true}}
               (change! {:language-model {:model "small" :text-cleanup nil} :transcription {:model nil}})))
        (is (= {} (change! {:language-model {:ask false}}))))
      (testing "ignores a name that is no setting"
        (is (= {} (change! {:language-model {:colour "red"} :fluree {:address "http://b"} :transcription {:sender "b"}})))))))


(deftest a-key-is-for-one-address
  (with-admin
    (fn [_ change!]
      (testing "so a new address takes an earlier change to it away"
        (change! {:language-model {:address "http://b/v1" :key "key of b"}})
        (is (= {:language-model {:address "http://c/v1"}} (change! {:language-model {:address "http://c/v1"}}))))
      (testing "but not one that comes with the address"
        (is (= {:language-model {:address "http://d/v1" :key "key of d"}}
               (change! {:language-model {:address "http://d/v1" :key "key of d"}}))))
      (testing "and the same address leaves it"
        (is (= "key of d" (get-in (change! {:language-model {:address "http://d/v1"}}) [:language-model :key]))))
      (testing "and it goes with the way back to the address of the configuration"
        (is (= {} (change! {:language-model {:address nil}})))
        (change! {:language-model {:address "http://b/v1" :key "key of b"}})
        (is (= {} (change! {:language-model {:address "http://a/v1"}}))))
      (testing "and one that is the same as in the configuration is kept, for the other address"
        (is (= {:address "http://b/v1" :key "key of a"}
               (:language-model (change! {:language-model {:address "http://b/v1" :key "key of a"}})))))
      (testing "and so are a username and a password"
        (change! {:email {:address "smtp://b:25" :sender "b@example.com" :username "b" :password "password of b"}})
        (is (= {:address "smtp://c:25" :sender "b@example.com"} (:email (change! {:email {:address "smtp://c:25"}}))))))))


(def ^:private words {:name "Words" :address "http://words/v1" :model "w" :key "key of words"})
(def ^:private tales {:name "Tales" :address "http://tales/v1" :model "t"})


(defn- in-use
  [changes]
  (select-keys (:language-model (server-setup/in-force configured changes)) [:address :model :key]))


(deftest more-providers
  (helpers/with-store
    (fn [store]
      (let [uid     (:user/uid (helpers/bootstrap-admin! store))
            use!    #(server-setup/change! store uid configured {:language-model {:provider %}})
            added   (server-setup/add-provider! store uid :language-model words)
            both    (server-setup/add-provider! store uid :language-model tales)
            [w t]   (map :id (get-in both [:language-model :providers]))
            of      (fn [changes id] (dissoc (some #(when (= id (:id %)) %) (get-in changes [:language-model :providers])) :id))]
        (testing "are in use once they are added"
          (is (= {:address "http://words/v1" :model "w" :key "key of words"} (in-use added)))
          (is (= {:address "http://tales/v1" :model "t" :key nil} (in-use both)) "without the key of another"))
        (testing "are kept in the order in which they came"
          (is (= [words (assoc tales :key nil)] (mapv #(dissoc % :id) (get-in both [:language-model :providers]))))
          (is (= both (server-setup/changes store))))
        (testing "are switched, each with its key, and nil is the one of the configuration"
          (is (= {:address "http://words/v1" :model "w" :key "key of words"} (in-use (use! w))))
          (is (= {:address "http://a/v1" :model "small" :key "key of a"} (in-use (use! nil)))))
        (testing "leave the jobs, and what was changed for the one of the configuration"
          (server-setup/change! store uid configured {:language-model {:ask true :model "big"}})
          (is (= {:address "http://tales/v1" :model "t" :key nil :text-cleanup true :ask true}
                 (:language-model (server-setup/in-force configured (use! t)))))
          (is (= {:address "http://a/v1" :model "big" :key "key of a"} (in-use (use! nil)))))
        (testing "do not take a key of the configuration's own away"
          (server-setup/change! store uid configured {:language-model {:address "http://b/v1" :key "key of b"}})
          (use! w)
          (server-setup/change! store uid configured {:language-model {:address "http://b/v1"}})
          (is (= {:address "http://b/v1" :model "big" :key "key of b"} (in-use (use! nil)))))
        (testing "change by themselves"
          (is (= (assoc words :model "w2") (of (server-setup/change-provider! store uid w {:model "w2"}) w)))
          (is (= (assoc tales :key "key of tales") (of (server-setup/change-provider! store uid t {:key "key of tales"}) t))))
        (testing "lose the key with a new address, unless one comes with it"
          (is (= {:name "Words" :address "http://new/v1" :model "w2" :key nil}
                 (of (server-setup/change-provider! store uid w {:address "http://new/v1"}) w)))
          (is (= {:name "Words" :address "http://newer/v1" :model "w2" :key "k"}
                 (of (server-setup/change-provider! store uid w {:address "http://newer/v1" :key "k"}) w)))
          (is (= "k" (:key (of (server-setup/change-provider! store uid w {:address "http://newer/v1"}) w))) "the same address leaves it"))
        (testing "belong to one service"
          (is (= :not-found (try (server-setup/change! store uid configured {:transcription {:provider w}})
                                 (catch ExceptionInfo ex (:refused (ex-data ex)))))))
        (testing "go, and the one in use stays"
          (use! t)
          (let [left (server-setup/remove-provider! store uid w)]
            (is (= [t] (map :id (get-in left [:language-model :providers]))))
            (is (= t (get-in left [:language-model :provider])))))
        (testing "go, and that of the configuration takes over from the one in use"
          (is (= {:address "http://b/v1" :model "big" :key "key of b"} (in-use (server-setup/remove-provider! store uid t)))))
        (testing "are refused when there is no such one"
          (doseq [f [#(use! w) #(server-setup/change-provider! store uid w {:model "x"}) #(server-setup/remove-provider! store uid w)]]
            (is (= :not-found (try (f) (catch ExceptionInfo ex (:refused (ex-data ex))))))))))))


(deftest the-setup-in-force
  (testing "is the configuration when nothing is changed"
    (is (= configured (server-setup/in-force configured {}))))
  (testing "has the changes over it"
    (is (= (assoc-in (assoc configured :transcription {:model "ears"}) [:language-model :model] "big")
           (server-setup/in-force configured {:language-model {:model "big"} :transcription {:model "ears"}}))))
  (testing "keeps a false"
    (is (false? (get-in (server-setup/in-force configured {:language-model {:text-cleanup false}}) [:language-model :text-cleanup]))))
  (testing "has no key, username or password of the configuration at another address"
    (is (= {:language-model {:address "http://b/v1" :model "small" :text-cleanup true :ask false}
            :email          {:address "smtp://b:25" :sender "a@example.com" :username "b"}}
           (server-setup/in-force configured {:language-model {:address "http://b/v1"} :email {:address "smtp://b:25" :username "b"}})))))


(deftest only-an-admin-changes-the-setup
  (helpers/with-store
    (fn [store]
      (helpers/insert-account! store {:uid "ann" :email "ann@example.com" :display-name "Ann"})
      (let [refusal #(try (server-setup/change! store % configured {:language-model {:model "big"}}) nil
                          (catch ExceptionInfo ex (:refused (ex-data ex))))]
        (testing "a member is refused"
          (is (= :admin-required (refusal "ann"))))
        (testing "so is someone who is nobody"
          (is (= :not-active (refusal "unknown"))))
        (testing "and nothing is changed"
          (is (= {} (server-setup/changes store))))))))


(deftest only-an-admin-changes-the-providers
  (helpers/with-store
    (fn [store]
      (let [uid (:user/uid (helpers/bootstrap-admin! store))
            id  (get-in (server-setup/add-provider! store uid :transcription words) [:transcription :provider])]
        (helpers/insert-account! store {:uid "ann" :email "ann@example.com" :display-name "Ann"})
        (doseq [f [#(server-setup/add-provider! store "ann" :transcription tales)
                   #(server-setup/change-provider! store "ann" id {:model "x"})
                   #(server-setup/remove-provider! store "ann" id)]]
          (is (= :admin-required (try (f) (catch ExceptionInfo ex (:refused (ex-data ex)))))))
        (is (= [(assoc words :id id)] (get-in (server-setup/changes store) [:transcription :providers])))))))
