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


(deftest answers-a-refusal-with-its-kind-and-message
  (testing "and 400 for a kind that has no status of its own"
    (let [{:keys [status body]} (errors/from-refusal (ex-info "Not so" {:refused :invalid-token}))]
      (is (= 400 status))
      (is (string/includes? (pr-str body) "invalid-token"))
      (is (string/includes? (pr-str body) "Not so"))))
  (testing "and the status of the kind"
    (is (= 409 (:status (errors/from-refusal (ex-info "Taken" {:refused :conflict}))))))
  (testing "and has none for any other exception"
    (doseq [ex [(ex-info "It broke" {:type :other}) (RuntimeException. "It broke")]]
      (is (nil? (errors/from-refusal ex))))))
