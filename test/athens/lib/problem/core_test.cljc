(ns athens.lib.problem.core-test
  (:require
    [athens.lib.problem.core :as problem]
    [clojure.edn             :as edn]
    [clojure.test            :refer [deftest is testing]]
    [malli.core              :as m]))


(defn- conflict
  []
  (problem/problem 409 :target-not-active "That account was removed."))


(def ^:private long-detail
  "The graph is \"loading\" its history. It has 12,000 pages, so this takes some minutes.\nTry again when the page list shows.")


(def ^:private unavailable
  (problem/problem 503 :unavailable long-detail))


(deftest what-an-answer-says-went-wrong
  (testing "is the detail for people"
    (is (= "That account was removed." (problem/detail (conflict))))
    (is (= long-detail (problem/detail unavailable))))
  (testing "is a text of its own when the answer says nothing"
    (doseq [response [{:status 500} {:status 502 :body "<html>"} {:status 404 :body {:title "Not found"}} nil]]
      (is (= "Something went wrong." (problem/detail response))))))


(deftest the-answer-for-an-error
  (testing "has the status in the response"
    (is (= 409 (:status (conflict))))
    (is (= 503 (:status unavailable))))
  (testing "has the same status in the body"
    (is (= 409 (:status (:body (conflict)))))
    (is (= 503 (:status (:body unavailable)))))
  (testing "names the kind for programs"
    (is (= "urn:athens:problem:target-not-active" (:type (:body (conflict))))))
  (testing "says the kind in words"
    (is (= "Target not active" (:title (:body (conflict))))))
  (testing "gives the detail to people as it is"
    (is (= "That account was removed." (:detail (:body (conflict)))))
    (is (= long-detail (:detail (:body unavailable)))))
  (testing "has nothing but the form of RFC 9457"
    (is (= #{:status :body} (set (keys (conflict)))))
    (is (= #{:type :title :status :detail} (set (keys (:body (conflict))))))))


(deftest the-kinds-with-their-own-status
  (testing "not found is 404"
    (is (= {:status 404
            :body   {:type "urn:athens:problem:not-found" :title "Not found" :status 404 :detail "No page."}}
           (problem/not-found "No page."))))
  (testing "validation failed is 400"
    (is (= {:status 400
            :body   {:type "urn:athens:problem:validation-failed" :title "Validation failed" :status 400 :detail "No title."}}
           (problem/validation-failed "No title."))))
  (testing "unauthorized is 401"
    (is (= {:status 401
            :body   {:type "urn:athens:problem:unauthorized" :title "Unauthorized" :status 401 :detail "Not logged in."}}
           (problem/unauthorized "Not logged in."))))
  (testing "forbidden is 403"
    (is (= {:status 403
            :body   {:type "urn:athens:problem:forbidden" :title "Forbidden" :status 403 :detail "Admins only."}}
           (problem/forbidden "Admins only.")))))


(deftest the-fields-as-a-schema
  (let [body (:body (conflict))]
    (testing "fit the body of an answer"
      (is (m/validate problem/fields body))
      (is (m/validate problem/fields (:body unavailable))))
    (testing "ask for every field of the body"
      (doseq [field [:type :title :status :detail]]
        (is (not (m/validate problem/fields (dissoc body field))) field)))
    (testing "ask for the right kind of value in each"
      (doseq [[field value] {:type :conflict :title 1 :status "409" :detail 2}]
        (is (not (m/validate problem/fields (assoc body field value))) field)))
    (testing "take what is wrong by field, which may be left out"
      (is (= [:type :title :status :detail :errors] (map first (rest problem/fields))))
      (is (m/validate problem/fields body))
      (is (m/validate problem/fields (assoc body :errors {:title ["missing"]})))
      (is (m/validate problem/fields (assoc body :errors {:body {:ops [{:title ["missing"]}] :id ["bad"]}}))))
    (testing "take fields that a caller adds"
      (is (m/validate problem/fields (assoc body :session-id "5b0e2a91c"))))
    (testing "are data only"
      (is (= problem/fields (edn/read-string (pr-str problem/fields)))))))
