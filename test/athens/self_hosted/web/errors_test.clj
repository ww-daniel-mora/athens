(ns athens.self-hosted.web.errors-test
  (:require
    [athens.self-hosted.web.errors :as errors]
    [clojure.string                :as string]
    [clojure.test                  :refer [deftest is testing]]
    [clojure.tools.logging.test    :as log-test]))


(def ^:private request
  {:request-method :post :uri "/api/v1/ops" :headers {"authorization" "Bearer the-token"}})


(defn- answer
  "The answer when the handler throws an error with the request in its data, and the
  text of the log."
  [type]
  (log-test/with-log
    (let [handler (errors/wrap-errors (fn [request] (throw (ex-info "It broke" {:type type :request request}))) pr-str)]
      [(handler request) (pr-str (map (juxt :message (comp str :throwable)) (log-test/the-log)))])))


(deftest answers-every-error-with-a-problem
  (testing "a body that cannot be read"
    (is (= 400 (:status (first (answer :muuntaja/decode))))))
  (testing "anything else, which it logs"
    (let [[{:keys [status body]} log] (answer :other)]
      (is (= 500 status))
      (is (string/includes? body "internal-error"))
      (is (string/includes? log ":other")))))


(deftest never-logs-the-request
  (doseq [type [:muuntaja/decode :other]
          text (answer type)]
    (is (not (string/includes? (pr-str text) "the-token")))))


(deftest knows-the-kind-of-a-refusal
  (testing "of the account store and of a library"
    (is (= :conflict (errors/refusal-kind (ex-info "Taken" {:secure-store/error :conflict}))))
    (is (= :invalid-token (errors/refusal-kind (ex-info "No token" {:refused :invalid-token})))))
  (testing "and none of any other exception"
    (doseq [ex [(ex-info "It broke" {:type :other}) (RuntimeException. "It broke")]]
      (is (nil? (errors/refusal-kind ex)))
      (is (nil? (errors/from-secure-store-exception ex))))))


(deftest answers-a-refusal-of-a-library-with-its-kind-and-message
  (doseq [kind [:invalid-password :invalid-token]]
    (is (= (errors/from-secure-store-exception (ex-info "Not so" {:secure-store/error kind}))
           (errors/from-secure-store-exception (ex-info "Not so" {:refused kind})))))
  (let [{:keys [status body]} (errors/from-secure-store-exception (ex-info "Not so" {:refused :invalid-token}))]
    (is (= 400 status))
    (is (string/includes? (pr-str body) "invalid-token"))
    (is (string/includes? (pr-str body) "Not so"))))
