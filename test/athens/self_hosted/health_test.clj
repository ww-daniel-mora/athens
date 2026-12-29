(ns athens.self-hosted.health-test
  (:require
    [athens.self-hosted.health :as health]
    [clojure.edn               :as edn]
    [clojure.java.io           :as io]
    [clojure.test              :refer [deftest is testing]]
    [org.httpkit.server        :as http])
  (:import
    (java.util.concurrent
      CountDownLatch
      TimeUnit)))


(defn- with-server
  "Calls `(f url)` while a server answers each request with `(handler request)`."
  [handler f]
  (let [server (http/run-server handler {:port 0 :legacy-return-value? false :ip "127.0.0.1"})]
    (try
      (f (str "http://127.0.0.1:" (http/server-port server) "/v1"))
      (finally @(http/server-stop! server {:timeout 0})))))


(deftest the-ai-services
  (testing "are off when none is set up"
    (is (= {:language-model :off :transcription :off :embeddings :off}
           ((health/ai-services-check {})))))

  (testing "each have a state of their own"
    (with-server (fn [{:keys [headers]}] {:status (if (get headers "authorization") 200 401)})
      (fn [url]
        (is (= {:language-model :answers :transcription :refuses-key :embeddings :no-answer}
               ((health/ai-services-check {:language-model {:url url :model "m" :key "sesame"}
                                           :transcription  {:url url :model "m"}
                                           ;; Nothing listens on port 1.
                                           :embeddings     {:url "http://127.0.0.1:1/v1" :model "m"}})))))))

  (testing "are asked at the same time"
    ;; Each is answered only once all three have asked.
    (let [all-asked (CountDownLatch. 3)]
      (with-server (fn [_]
                     (.countDown all-asked)
                     {:status (if (.await all-asked 2 TimeUnit/SECONDS) 200 500)})
        (fn [url]
          (let [settings {:url url :model "m"}]
            (is (= {:language-model :answers :transcription :answers :embeddings :answers}
                   ((health/ai-services-check {:language-model settings :transcription settings :embeddings settings})))))))))

  (testing "are all those that the configuration knows"
    (let [settings (edn/read-string (slurp (io/resource "config.default.edn")))]
      (is (= (set (for [[key value] settings
                        :when (and (map? value) (contains? value :url) (contains? value :model))]
                    key))
             (set (keys ((health/ai-services-check {})))))))))
