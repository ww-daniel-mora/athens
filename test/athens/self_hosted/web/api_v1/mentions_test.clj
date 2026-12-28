(ns athens.self-hosted.web.api-v1.mentions-test
  (:require
    [athens.common-db                             :as common-db]
    [athens.common-events                         :as common-events]
    [athens.common-events.graph.atomic            :as atomic-ops]
    [athens.common-events.resolver.atomic         :as resolver]
    [athens.features.meaning.core                 :as meaning]
    [athens.self-hosted.op-log-test-helpers       :as op-log-helpers]
    [athens.self-hosted.secure-store-test-helpers :as helpers]
    [athens.self-hosted.web.api-v1                :as api-v1]
    [clojure.test                                 :refer [deftest is testing]]
    [datascript.core                              :as d]))


(defn- mentions
  "The response for a text, with a graph that has the pages Car and Mortgage."
  [text & {:keys [meaning session] :or {session {:user/uid "ann"}}}]
  (helpers/with-store
    (fn [store]
      (helpers/insert-account! store {:uid "ann" :email "ann@example.com" :display-name "Ann"})
      (let [conn (common-db/create-conn)]
        (doseq [title ["Car" "Mortgage"]]
          (d/reset-conn! conn (:db (resolver/apply-event @conn (common-events/build-atomic-event (atomic-ops/make-page-new-op title))))))
        ((api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) {:config {:in-memory? true}} nil store nil {:meaning meaning})
         {:request-method :post :uri "/api/v1/mentions" :session session :body-params {:text text}})))))


(def ^:private car {:title "Car" :start 4 :end 7 :sure true})


(deftest pages-that-a-text-mentions
  (testing "are those that it names"
    (is (= [200 {:mentions [car]}] ((juxt :status :body) (mentions "The car and the loan.")))))
  (testing "are also those that it means, with the search by meaning"
    (with-redefs [meaning/alike (fn [_ titles texts] (mapv (fn [text] (mapv #(if (and (= "Mortgage" %) (re-find #"loan" text)) 0.5 0.0) titles)) texts))]
      (is (= [car {:title "Mortgage" :start 16 :end 20 :sure false}]
             (:mentions (:body (mentions "The car and the loan" :meaning {})))))))
  (testing "are those that it names when the service for the meaning fails"
    (doseq [type [:ai-service/unanswered :ai-service/refused :meaning/other-dimensions]]
      (with-redefs [meaning/alike (fn [& _] (throw (ex-info "no" {:type type})))]
        (is (= [car] (:mentions (:body (mentions "The car and the loan" :meaning {})))))))))


(deftest no-answer
  (testing "without an account"
    (is (= 401 (:status (mentions "car" :session nil)))))
  (testing "for no text or a very long one"
    (is (= [400 400 200] (map (comp :status mentions) ["" (apply str (repeat 20001 "a")) (apply str (repeat 20000 "a"))])))))
