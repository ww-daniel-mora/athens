(ns athens.self-hosted.web.api-v1.transcriptions-test
  (:require
    [athens.common-db                                :as common-db]
    [athens.self-hosted.op-log-test-helpers          :as op-log-helpers]
    [athens.self-hosted.secure-store-test-helpers    :as helpers]
    [athens.self-hosted.web.api-v1                   :as api-v1]
    [clojure.java.io                                 :as io]
    [clojure.string                                  :as string]
    [clojure.test                                    :refer [deftest is testing]]
    [org.httpkit.server                              :as http]
    [ring.middleware.multipart-params                :as multipart-params])
  (:import
    (java.io
      ByteArrayInputStream
      File)))


(defn- with-api
  "Calls `(f transcribe)` with an API whose speech service answers each request with
  `(speech-service request)`, or has none when that is nil. `transcribe` sends a
  recording of this type and returns the response."
  [speech-service f]
  (helpers/with-store
    (fn [store]
      (helpers/insert-account! store {:uid "ann" :email "ann@example.com" :display-name "Ann"})
      (let [server  (when speech-service
                      (http/run-server (multipart-params/wrap-multipart-params
                                         (fn [{:keys [multipart-params] :as request}]
                                           (try
                                             (speech-service request)
                                             (finally (io/delete-file (get-in multipart-params ["file" :tempfile]))))))
                                       {:port 0 :legacy-return-value? false :ip "127.0.0.1"}))
            config  {:config {:in-memory?    true
                              :transcription {:url   (when server (str "http://127.0.0.1:" (http/server-port server) "/v1"))
                                              :model "small"}}}
            handler (api-v1/make-handler {:conn (common-db/create-conn)} (op-log-helpers/new-op-log) config nil store nil)]
        (try
          (f (fn [content-type & {:keys [session field] :or {session {:user/uid "ann"} field "file"}}]
               (let [body (.getBytes (str "--x\r\nContent-Disposition: form-data; name=\"" field "\"; filename=\"blob\"\r\nContent-Type: " content-type "\r\n\r\nsound\r\n--x--\r\n"))]
                 (handler {:request-method :post
                           :uri            "/api/v1/transcriptions"
                           :session        session
                           :headers        {"content-type" "multipart/form-data; boundary=x" "content-length" (str (alength body))}
                           :body           (ByteArrayInputStream. body)}))))
          (finally (some-> server http/server-stop! deref)))))))


(defn- saying
  [text]
  (constantly {:status 200 :body (str "{\"text\": \"" text "\"}")}))


(defn- recordings-on-disk
  []
  (count (filter #(string/starts-with? (.getName ^File %) "ring-multipart-") (.listFiles (File. (System/getProperty "java.io.tmpdir"))))))


(deftest a-recording
  (testing "becomes text on one line"
    (with-api (saying " Buy milk\\n and  bread.\\n")
      #(is (= {:status 200 :body {:text "Buy milk and bread."}} (select-keys (% "audio/webm") [:status :body])))))

  (testing "with nothing in it becomes an empty text"
    (with-api (saying "") #(is (= {:text ""} (:body (% "audio/webm"))))))

  (testing "goes to the service with a name that says the format"
    (let [sent (atom [])]
      (with-api (fn [{:keys [uri multipart-params]}]
                  (swap! sent conj [uri (get-in multipart-params ["file" :filename]) (slurp (get-in multipart-params ["file" :tempfile])) (get multipart-params "model")])
                  {:status 200 :body "{\"text\": \"a\"}"})
        (fn [transcribe]
          (run! transcribe ["audio/webm;codecs=opus" "audio/mp4" "audio/ogg; codecs=opus"])))
      (is (= [["/v1/audio/transcriptions" "recording.webm" "sound" "small"]
              ["/v1/audio/transcriptions" "recording.mp4" "sound" "small"]
              ["/v1/audio/transcriptions" "recording.ogg" "sound" "small"]]
             @sent))))

  (testing "is not kept, whatever comes of it"
    (let [before (recordings-on-disk)]
      (with-api (saying "a") (fn [transcribe] (transcribe "audio/webm") (transcribe "image/png")))
      (with-api (constantly {:status 500}) #(% "audio/webm"))
      (with-api nil #(% "audio/webm"))
      (is (= before (recordings-on-disk))))))


(deftest no-text
  (testing "without an account"
    (with-api (saying "a") #(is (= 401 (:status (% "audio/webm" :session nil))))))

  (testing "without a speech service"
    (with-api nil #(is (= 404 (:status (% "audio/webm"))))))

  (testing "for a request without a recording, or with a file of another kind"
    (with-api (saying "a")
      (fn [transcribe]
        (is (= 400 (:status (transcribe "audio/webm" :field "sound"))))
        (is (= 415 (:status (transcribe "image/png")))))))

  (testing "when the service is away or answers something else, and the caller can try again"
    (doseq [answer [{:status 500} {:status 200 :body "<html>"} {:status 200 :body "{\"error\": \"diary\"}"}]]
      (with-api (constantly answer) #(is (= 503 (:status (% "audio/webm"))) answer))))

  (testing "when the service refuses, and what it said stays here"
    (with-api (constantly {:status 401 :body "bad key hunter2"})
      (fn [transcribe]
        (let [response (transcribe "audio/webm")]
          (is (= 502 (:status response)))
          (is (not (string/includes? (pr-str response) "hunter2"))))))))


(deftest several-recordings
  (testing "beyond two at once are told to wait, and one that is done makes room"
    (let [arrived (atom 0)
          go-on   (promise)]
      (with-api (fn [_] (swap! arrived inc) (deref go-on 10000 nil) {:status 200 :body "{\"text\": \"a\"}"})
        (fn [transcribe]
          (let [first-two (doall (repeatedly 2 #(future (transcribe "audio/webm"))))]
            (while (< @arrived 2) (Thread/sleep 5))
            (is (= 503 (:status (transcribe "audio/webm"))))
            (deliver go-on true)
            (is (= [200 200] (map (comp :status deref) first-two)))
            (is (= 200 (:status (transcribe "audio/webm"))))))))))
