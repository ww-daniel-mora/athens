(ns athens.self-hosted.web.api-v1.collection-test
  "What every list of the API promises."
  (:require
    [athens.self-hosted.web.api-v1.collection :as collection]
    [clojure.test                             :refer [deftest is testing]]))


(defn- ask
  ([items query] (ask items query "letters"))
  ([items query list-name]
   (collection/answer query {:list-name       list-name
                             :position        identity
                             :position-schema [:or :int :string]
                             :fetch           (collection/sorted identity items)})))


(defn- next-cursor
  [response]
  (get-in response [:body :meta :next-cursor]))


(defn- all
  "Every item, in pieces of `limit`. `items-at` gives the list at each request."
  [items-at limit]
  (into []
        (comp cat (take 100))
        (iteration (fn [[n cursor]]
                     (let [response (ask (items-at n) (cond-> {:limit limit} cursor (assoc :cursor cursor)))]
                       (assoc response :n n)))
                   :initk [0 nil]
                   :vf (comp :data :body)
                   :kf #(when-some [cursor (next-cursor %)] [(inc (:n %)) cursor]))))


(deftest a-list-in-pieces
  (testing "gives every item once, in order"
    (doseq [size [0 1 2 3 7] limit [1 2 3 10]]
      (is (= (vec (range size)) (all (constantly (reverse (range size))) limit)) [size limit])))
  (testing "has a cursor only when there is more"
    (is (nil? (next-cursor (ask [1 2] {:limit 2}))))
    (is (some? (next-cursor (ask [1 2 3] {:limit 2})))))
  (testing "neither misses nor repeats when the list changes meanwhile"
    (is (= [1 2 3 4] (all {0 [1 2 3 4] 1 [0 1 2 3 4] 2 [3 4]} 2)))
    (is (= [1 2 4] (all {0 [1 2 3 4] 1 [1 4]} 2)))))


(deftest cursors
  (let [cursor (next-cursor (ask ["a" "é/+?" "z"] {:limit 2}))]
    (testing "can be put in an address as they are"
      (is (re-matches #"[A-Za-z0-9_-]+" cursor)))
    (testing "of another list are refused, and what is none"
      (is (= 200 (:status (ask ["a"] {:cursor cursor}))))
      (doseq [response [(ask ["a"] {:cursor cursor} "numbers") (ask ["a"] {:cursor "x"}) (ask ["a"] {:cursor "%%%"}) (ask ["a"] {:cursor ""})]]
        (is (= 400 (:status response)))
        (is (= "urn:athens:problem:validation-failed" (get-in response [:body :type])))))
    (testing "that were forged are refused, so that nothing else gets into a query"
      (let [forged (.encodeToString (java.util.Base64/getUrlEncoder) (.getBytes (pr-str ["letters" {:drop "it"}])))]
        (is (= 400 (:status (ask ["a"] {:cursor forged}))))))))


(deftest the-newest-first
  (is (= [3 2 1] (get-in (collection/answer {} {:list-name "n" :position identity :position-schema :int
                                                :fetch (collection/sorted identity [2 3 1] collection/newest-first)})
                         [:body :data]))))
