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
