(ns athens.features.provider-groups.core-test
  (:require
    [athens.features.provider-groups.core         :as provider-groups]
    [athens.self-hosted.secure-store-test-helpers :as helpers]
    [clojure.test                                 :refer [deftest is testing]]
    [next.jdbc                                    :as jdbc]))


(defn- with-people
  "A store with the admin `root` and the members `ann` and `bob`."
  [f]
  (helpers/with-store
    (fn [store]
      (helpers/insert-account! store {:uid "root" :email "root@example.com" :display-name "Root" :role :admin})
      (helpers/insert-account! store {:uid "ann" :email "ann@example.com" :display-name "Ann"})
      (helpers/insert-account! store {:uid "bob" :email "bob@example.com" :display-name "Bob"})
      (f store))))


(deftest the-groups-of-an-account
  (with-people
    (fn [store]
      (testing "are none before the provider said any"
        (is (= [] (provider-groups/of store "ann"))))
      (testing "are what it said last, by name, each once"
        (is (nil? (provider-groups/remember! store "ann" ["family" "dnd" "work" "dnd"])))
        (is (= ["dnd" "family" "work"] (provider-groups/of store "ann")))
        (provider-groups/remember! store "ann" ["dnd" "admins"])
        (is (= ["admins" "dnd"] (provider-groups/of store "ann"))))
      (testing "are the same in a transaction"
        (jdbc/with-transaction [tx (:datasource store)]
                               (is (= ["admins" "dnd"] (provider-groups/of tx "ann")))))
      (testing "are nobody else's"
        (is (= [] (provider-groups/of store "bob")))
        (provider-groups/remember! store "bob" ["dnd"])
        (provider-groups/remember! store "bob" [])
        (is (= [] (provider-groups/of store "bob")))
        (is (= ["admins" "dnd"] (provider-groups/of store "ann"))))
      (testing "keep their name to the letter"
        (provider-groups/remember! store "ann" ["/a b/ç" "DnD" "dnd" " dnd"])
        (is (= [" dnd" "/a b/ç" "DnD" "dnd"] (provider-groups/of store "ann"))))
      (testing "leave out what is no name"
        (provider-groups/remember! store "ann" [nil "" "  " 7 {:a 1} "dnd"])
        (is (= ["dnd"] (provider-groups/of store "ann"))))
      (testing "are none after a sign-in without any"
        (provider-groups/remember! store "ann" nil)
        (is (= [] (provider-groups/of store "ann")))))))


(deftest groups-count-for-seven-days
  (with-people
    (fn [store]
      (is (= 7 provider-groups/days))
      (provider-groups/remember! store "ann" ["dnd"])
      (helpers/pass-days! store 6.99)
      (is (= ["dnd"] (provider-groups/of store "ann")))
      (helpers/pass-days! store 0.02)
      (is (= [] (provider-groups/of store "ann")))
      (testing "and again after the next sign-in"
        (provider-groups/remember! store "ann" ["dnd"])
        (is (= ["dnd"] (provider-groups/of store "ann")))))))


;; Who becomes an admin is in the contract of athens.features.accounts, which says so.
(deftest what-the-configuration-says
  (with-people
    (fn [store]
      (provider-groups/remember! store "ann" ["dnd" "keepers"])
      (provider-groups/remember! store "bob" ["dnd"])
      (testing "leaves the groups as they were"
        (is (nil? (provider-groups/configure! store {:source :sign-in :admin-group "keepers"})))
        (is (= [["dnd" "keepers"] ["dnd"]] (map #(provider-groups/of store %) ["ann" "bob"]))))
      (testing "takes everyone out of their groups when groups are not used"
        (is (nil? (provider-groups/configure! store {:source nil :admin-group "dnd"})))
        (is (= [[] []] (map #(provider-groups/of store %) ["ann" "bob"])))))))


;; What a directory says itself is in the contract of athens.features.provisioning.
(deftest groups-of-a-directory-instead
  (with-people
    (fn [store]
      (provider-groups/remember! store "ann" ["dnd"])
      (testing "take those of the sign-ins away"
        (provider-groups/configure! store {:source :directory})
        (is (= [] (provider-groups/of store "ann"))))
      (testing "and nothing that a sign-in says counts any more"
        (provider-groups/remember! store "ann" ["dnd"])
        (is (= [] (provider-groups/of store "ann"))))
      (testing "until the configuration says so"
        (provider-groups/configure! store {:source :sign-in})
        (provider-groups/remember! store "ann" ["dnd"])
        (is (= [] (provider-groups/of-directory store)) "a sign-in does not say what groups there are")
        (is (= ["dnd"] (provider-groups/of store "ann")))))))
