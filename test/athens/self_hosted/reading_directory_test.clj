(ns athens.self-hosted.reading-directory-test
  (:require
    [athens.lib.ldap.core                         :as ldap]
    [athens.self-hosted.reading-directory         :as reading-directory]
    [athens.self-hosted.secure-store-test-helpers :refer [soon?]]
    [clojure.test                                 :refer [deftest is testing]]
    [clojure.tools.logging.test                   :as log-test])
  (:import
    (clojure.lang
      ExceptionInfo)))


(defn- problem
  [id why]
  {:external-id id :why why})


(deftest what-the-log-says
  (let [told  (atom nil)
        lines (fn [problems]
                (log-test/with-log
                  (#'reading-directory/tell-news! told problems)
                  (mapv :message (log-test/the-log))))
        said? (fn [part lines]
                (and (= 1 (count lines)) (.contains ^String (first lines) part)))]
    (testing "is each problem once, for as long as it is there"
      (is (said? "No address. {:id x-cy}" (lines [(problem "x-cy" "No address.")])))
      (is (= [] (lines [(problem "x-cy" "No address.")])))
      (is (said? "No address. {:id x-di}" (lines [(problem "x-cy" "No address.") (problem "x-di" "No address.")])))
      (is (said? "It does not answer." (lines [(problem nil "It does not answer.")]))))
    (testing "is that all is well, once"
      (is (said? "Athens has everyone" (lines [])))
      (is (= [] (lines []))))
    (testing "is a problem that comes back"
      (is (said? "No address. {:id x-cy}" (lines [(problem "x-cy" "No address.")]))))))


(deftest reading
  (testing "goes on, whatever goes wrong, until it is stopped"
    (let [reads   (atom 0)
          follows (atom [])]
      (with-redefs [reading-directory/minute-ms 5
                    ldap/reader                 (fn [_]
                                                  #(let [n (swap! reads inc)]
                                                     (if (= 2 n) (throw (ex-info "It does not answer." {})) n)))]
        (let [reading (reading-directory/start! {:minutes 1} (fn [found]
                                                               (swap! follows conj found)
                                                               (throw (IllegalStateException. "not now"))))]
          (is (soon? #(<= 4 (count @follows))))
          (is (= [1 3 4 5] (take 4 @follows)))
          (reading-directory/stop! reading)
          (Thread/sleep 50)
          (let [before @reads]
            (Thread/sleep 100)
            (is (= before @reads))))))))


(deftest what-could-not-be-read
  (testing "is what is wrong, and nothing is followed"
    (is (= [(problem nil "It does not answer.")]
           (#'reading-directory/read-and-follow! #(throw (ex-info "It does not answer." {})) (fn [_] (is false)))))))


(deftest wrong-settings
  (testing "stop the server from starting"
    (doseq [minutes [nil 0 -1 1.5 "5"]]
      (is (thrown-with-msg? ExceptionInfo #":minutes of :ldap" (reading-directory/start! {:url "ldap://localhost" :minutes minutes} identity)) (pr-str minutes)))
    (is (thrown-with-msg? ExceptionInfo #":base-dn of :ldap" (reading-directory/start! {:url "ldap://localhost" :minutes 5} identity)))))
