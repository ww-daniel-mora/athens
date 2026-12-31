(ns athens.lib.ai-service.core-test
  (:require
    [athens.lib.ai-service.core :as ai-service]
    [clojure.data.json          :as json]
    [clojure.java.io            :as io]
    [clojure.string             :as string]
    [clojure.test               :refer [deftest is testing]]
    [org.httpkit.server         :as http]
    [ring.middleware.multipart-params :as multipart-params])
  (:import
    (java.io
      File)
    (java.net
      InetAddress
      ServerSocket)
    (java.nio.file
      Files)))


(defn- with-server
  "Calls `(f url)` while a server answers each request with `(handler request)`."
  [handler f]
  (let [server (http/run-server handler {:port 0 :legacy-return-value? false :ip "127.0.0.1"})]
    (try
      (f (str "http://127.0.0.1:" (http/server-port server) "/v1"))
      (finally @(http/server-stop! server {:timeout 0})))))


(defn- failure
  "What `f` throws: its data, and all that it and its causes say as `:text`."
  [f]
  (try
    (f)
    nil
    (catch Exception ex
      (assoc (ex-data ex) :text (string/join " " (map #(str (ex-message %) (ex-data %)) (take-while some? (iterate ex-cause ex))))))))


(defn- answering
  "The failure of a question to a service that answers with this response."
  [response]
  (with-server (constantly response)
    #(failure (fn [] (ai-service/ask! (ai-service/service {:url % :model "m" :key "sesame"}) "/embeddings" {:input "my diary"})))))


(deftest settings-of-a-service
  (testing "there is none without an address"
    (is (nil? (ai-service/service {:url nil :model "m"})))
    (is (nil? (ai-service/service {:url "" :model "m"})))
    (is (nil? (ai-service/service {:url " \n" :model "m"}))))

  (testing "an address that cannot be used is refused, and not shown"
    (doseq [url ["host:8080/v1" "ftp://host/v1" "http://" "http://a b/v1" "http://me:hunter2@host/v1" "http://host/v1?key=hunter2" "http://host/v1#hunter2" "http://my_host/v1" "http://host:99999/v1" "http://host:0/v1"]
            :let [{:keys [type text]} (failure #(ai-service/service {:url url :model "m"}))]]
      (is (= :ai-service/bad-settings type) url)
      (is (not (string/includes? text "hunter2")) url)))

  (testing "an address can be https, in capitals too, and has a port or none"
    (doseq [url ["https://host/v1" "HTTPS://host/v1" "http://host:65535/v1"]]
      (is (some? (ai-service/service {:url url :model "m"})) url)))

  (testing "a service without a model, or with an odd time limit, is refused"
    (doseq [odd [{:model nil} {:model " "} {:timeout-ms "200"} {:timeout-ms 0}]]
      (is (= :ai-service/bad-settings (:type (failure #(ai-service/service (merge {:url "http://host/v1" :model "m"} odd))))) odd)))

  (testing "a service does not show its key when it is printed"
    (is (not (string/includes? (pr-str (ai-service/service {:url "http://host/v1" :model "m" :key "hunter2"})) "hunter2"))))

  (testing "a key that cannot be used is refused, and not shown"
    (let [{:keys [type text]} (failure #(ai-service/service {:url "http://host/v1" :model "m" :key "hunter2\nX: y"}))]
      (is (= :ai-service/bad-settings type))
      (is (not (string/includes? text "hunter2"))))))


(deftest a-question
  (let [asked (atom [])
        ask   (fn [settings path body]
                (with-server (fn [request]
                               (swap! asked conj (-> (select-keys request [:uri :request-method :headers])
                                                     (assoc :body (json/read-str (slurp (:body request))))))
                               {:status 200 :body "{\"data\": [{\"text\": \"grün\"}], \"usage\": {\"total\": 7}}"})
                  #(ai-service/ask! (ai-service/service (assoc settings :url (str % (:end settings)))) path body)))]
    (testing "returns the answer with keywords as keys"
      (is (= {:data [{:text "grün"}] :usage {:total 7}}
             (ask {:model "small" :key " sesame\n" :end "/"} "/embeddings" {:input ["blå" "two"] :dimensions 256}))))

    (testing "goes to the path under the address, with the body and the model"
      (let [{:keys [uri request-method body]} (peek @asked)]
        (is (= "/v1/embeddings" uri))
        (is (= :post request-method))
        (is (= {"input" ["blå" "two"] "dimensions" 256 "model" "small"} body))))

    (testing "has the key when there is one"
      (is (= "Bearer sesame" (get-in (peek @asked) [:headers "authorization"])))
      (ask {:model "other"} "/chat/completions" {:n 1})
      (is (= "/v1/chat/completions" (:uri (peek @asked))))
      (is (= {"n" 1 "model" "other"} (:body (peek @asked))))
      (is (not (contains? (:headers (peek @asked)) "authorization")))
      (ask {:model "other" :key " "} "/embeddings" {})
      (is (not (contains? (:headers (peek @asked)) "authorization"))))))


(deftest a-question-about-a-file
  (let [asked  (atom nil)
        file   (File/createTempFile "athens-test" ".bin")
        sound  (byte-array (range -128 128))
        handle (multipart-params/wrap-multipart-params
                 (fn [{:keys [uri headers multipart-params]}]
                   (reset! asked {:uri uri :key (get headers "authorization") :fields (dissoc multipart-params "file")
                                  :name (get-in multipart-params ["file" :filename])
                                  :bytes (seq (Files/readAllBytes (.toPath ^File (get-in multipart-params ["file" :tempfile]))))})
                   {:status 200 :body "{\"text\": \"grün\"}"}))]
    (try
      (io/copy sound file)
      (testing "returns the answer with keywords as keys"
        (is (= {:text "grün"}
               (with-server handle
                 #(ai-service/ask-about-file! (ai-service/service {:url % :model "small" :key "sesame"})
                                              "/audio/transcriptions" file "note.webm" {:prompt "blå\nline"})))))
      (testing "sends the file as it is, its name, the fields, the model and the key"
        (is (= {:uri    "/v1/audio/transcriptions"
                :key    "Bearer sesame"
                :fields {"prompt" "blå\nline" "model" "small"}
                :name   "note.webm"
                :bytes  (seq sound)}
               @asked)))
      (testing "fails as any question does"
        (doseq [[status type] {503 :ai-service/unanswered 413 :ai-service/refused}]
          (is (= {:type type :status status}
                 (dissoc (with-server (constantly {:status status})
                           (fn [url]
                             (failure #(ai-service/ask-about-file! (ai-service/service {:url url :model "m"}) "/a" file "n" {}))))
                         :text)))))
      (finally (io/delete-file file true)))))


(deftest no-useful-answer
  (testing "a service that is away has not answered"
    (let [url (with-server (constantly nil) identity)]
      (is (= {:type :ai-service/unanswered}
             (dissoc (failure #(ai-service/ask! (ai-service/service {:url url :model "m"}) "/embeddings" {})) :text)))))

  (testing "a thread that is interrupted closes the connection"
    (with-open [server (ServerSocket. 0 1 (InetAddress/getByName "127.0.0.1"))]
      (let [service (ai-service/service {:url (str "http://127.0.0.1:" (.getLocalPort server) "/v1") :model "m"})
            asking  (future (ai-service/ask! service "/embeddings" {}))]
        (with-open [connection (.accept server)]
          (.setSoTimeout connection 5000)
          (future-cancel asking)
          ;; Reads to the end, which only comes when the other side closes.
          (is (string? (slurp (.getInputStream connection))))))))

  (testing "one that is too slow has not answered, also when it has begun to"
    (with-server (fn [request]
                   (http/as-channel request {:on-open #(http/send! % {:status 200 :body "{"} false)}))
      (fn [url]
        (let [started (System/nanoTime)]
          (is (= :ai-service/unanswered
                 (:type (failure #(ai-service/ask! (ai-service/service {:url url :model "m" :timeout-ms 200}) "/embeddings" {})))))
          (is (< (/ (- (System/nanoTime) started) 1e6) 5000))))))

  (testing "one that is busy or broken has not answered"
    (doseq [status [408 425 429 500 502 503 504]]
      (is (= {:type :ai-service/unanswered :status status} (dissoc (answering {:status status}) :text)))))

  (testing "an answer that cannot be read is none"
    (doseq [body ["" "<html>" "{\"data\":" "null" "5 errors" "[1]" "{\"a\": 1} <html>" (string/join (repeat 100000 "["))]]
      (is (= {:type :ai-service/unanswered :status 200} (dissoc (answering {:status 200 :body body}) :text)))))

  (testing "every other status refuses the question"
    (doseq [status [302 400 401 404 413 422]]
      (is (= {:type :ai-service/refused :status status} (dissoc (answering {:status status :headers {"Location" "/"}}) :text)))))

  (testing "no exception holds the key, the address, the question or the answer"
    (let [away     (with-server (constantly nil) identity)
          ask      (fn [url]
                     (failure #(ai-service/ask! (ai-service/service {:url url :model "m" :key "sesame" :timeout-ms 300})
                                                "/embeddings" {:input "my diary"})))
          failures (concat [(ask away)
                            (with-server #(http/as-channel % {}) ask)]
                           (map answering [{:status 401 :body "bad key sesame for my diary"}
                                           {:status 500 :body "my diary"}
                                           {:status 200 :body "my diary"}
                                           {:status 200 :body "{\"my diary\""}]))]
      (is (= 6 (count failures)))
      (doseq [{:keys [text]} failures
              secret         ["sesame" "my diary" "127.0.0.1"]]
        (is (not (string/includes? text secret)))))))


(deftest the-state-of-a-service
  (let [state     (fn [settings url] (ai-service/state (ai-service/service (merge {:url url :model "m"} settings))))
        answering (fn [status] (with-server (constantly {:status status}) #(state {} %)))]
    (testing "is off when there is none"
      (is (= :off (ai-service/state nil))))

    (testing "asks for the list of models only, with the key"
      (let [asked (atom [])]
        (is (= :answers (with-server (fn [request]
                                       (swap! asked conj [(:request-method request) (:uri request) (get-in request [:headers "authorization"])])
                                       {:status 200 :body "{}"})
                          #(state {:key "sesame"} %))))
        (is (= [[:get "/v1/models" "Bearer sesame"]] @asked))))

    (testing "is an answer also without such a list, or when it cannot be read"
      (doseq [status [200 302 400 404 405 429]]
        (is (= :answers (answering status)) status)))

    (testing "tells when the key is refused"
      (doseq [status [401 403]]
        (is (= :refuses-key (answering status)) status))
      (is (= :refuses-key (with-server (constantly {:status 400 :body "[{\"error\": {\"message\": \"Please pass a valid API key\"}}]"}) #(state {} %)))
          "in the way of Google"))

    (testing "is no answer from one that is broken or away"
      (doseq [status [500 502 503 504]]
        (is (= :no-answer (answering status)) status))
      (is (= :no-answer (state {} (with-server (constantly nil) identity)))))

    (testing "waits a few seconds at most, or less when the settings say so"
      (doseq [[timeout-ms at-most] [[120000 5000] [200 1500]]]
        (with-server #(http/as-channel % {})
          (fn [url]
            (let [started (System/nanoTime)]
              (is (= :no-answer (state {:timeout-ms timeout-ms} url)))
              (is (< (/ (- (System/nanoTime) started) 1e6) at-most)))))))))
