(ns athens.self-hosted.web.api-v1.rewrites-test
  (:require
    [athens.common-db                             :as common-db]
    [athens.self-hosted.op-log-test-helpers       :as op-log-helpers]
    [athens.self-hosted.secure-store-test-helpers :as helpers]
    [athens.self-hosted.web.api-v1                :as api-v1]
    [clojure.data.json                            :as json]
    [clojure.string                               :as string]
    [clojure.test                                 :refer [deftest is testing]]
    [org.httpkit.server                           :as http]))


(defn- with-api
  "Calls `(f rewrite)` with an API whose language model answers each request with
  `(model body)`, or has none when that is nil. `rewrite` sends a text and returns the
  response."
  [model f]
  (helpers/with-store
    (fn [store]
      (helpers/insert-account! store {:uid "ann" :email "ann@example.com" :display-name "Ann"})
      (let [server  (when model
                      (http/run-server (fn [{:keys [uri body]}]
                                         (model (assoc (json/read-str (slurp body) :key-fn keyword) :uri uri)))
                                       {:port 0 :legacy-return-value? false :ip "127.0.0.1"}))
            config  {:config {:in-memory?   true
                              :language-model {:url   (when server (str "http://127.0.0.1:" (http/server-port server) "/v1"))
                                               :model "writer"
                                               :text-cleanup? true}}}
            handler (api-v1/make-handler {:conn (common-db/create-conn)} (op-log-helpers/new-op-log) config nil store nil)]
        (try
          (f (fn [kind text & {:keys [session] :or {session {:user/uid "ann"}}}]
               (handler {:request-method :post
                         :uri            "/api/v1/rewrites"
                         :session        session
                         :body-params    {:kind kind :text text}})))
          (finally (some-> server http/server-stop! deref)))))))


(defn- saying
  [text & {:as more}]
  (constantly {:status 200 :body (json/write-str {:choices [(merge {:message {:role "assistant" :content text}} more)]})}))


(defn- new-text
  "What becomes of `before` when the model says `text`."
  [before text & {:keys [kind] :or {kind "cleanUp"}}]
  (with-api (saying text) #(let [{:keys [status body]} (% kind before)]
                             (if (= 200 status) (:text body) status))))


(deftest a-text
  (testing "comes back as the model wrote it"
    (is (= "Buy milk." (new-text "um buy milk" "Buy milk.\n"))))

  (testing "goes to the model as one note, with a task for each kind"
    (let [asked (atom [])]
      (with-api (fn [body] (swap! asked conj body) ((saying "a") body))
        (fn [rewrite] (rewrite "cleanUp" "um yes") (rewrite "summary" "um yes")))
      (is (= [["/v1/chat/completions" "writer" ["system" "user"] "<note>\num yes\n</note>"]]
             (distinct (map (fn [{:keys [uri model messages]}] [uri model (map :role messages) (:content (last messages))]) @asked))))
      (is (apply not= (map (comp :content first :messages) @asked)))))

  (testing "has no thoughts of the model, and no marks of the note"
    (is (= "Yes." (new-text "um yes" "<think>\nHm.\n</think>\n\n<note>\nYes.\n</note>"))))

  (testing "stays on one line when it was on one, and keeps its lines when it had some"
    (is (= "One. Two." (new-text "one two" "One.\n\nTwo.")))
    (is (= "one\ntwo" (new-text "one\ntoo" "one\ntwo")))))


(deftest links
  (let [before "um see [[Ann Lee]] and ((a1b2c3d4e)) #garden {{[[TODO]]}} at https://example.com/a?b=1."]
    (testing "are all there after a clean-up"
      (is (= "See [[Ann Lee]], ((a1b2c3d4e)) #garden {{[[TODO]]}} at https://example.com/a?b=1!"
             (new-text before "See [[Ann Lee]], ((a1b2c3d4e)) #garden {{[[TODO]]}} at https://example.com/a?b=1!"))))
    (testing "that a clean-up loses make it useless"
      (doseq [link ["[[Ann Lee]]" "((a1b2c3d4e))" "#garden" "{{[[TODO]]}}" "https://example.com/a?b=1"]]
        (is (= 502 (new-text before (string/replace before link "it"))) link))
      (is (= 502 (new-text "[[Ann]] and [[Ann]]" "[[Ann]]"))))
    (testing "need not be in a summary"
      (is (= "Ann." (new-text before "Ann." :kind "summary"))))))


(deftest no-text
  (testing "without an account"
    (with-api (saying "a") #(is (= 401 (:status (% "cleanUp" "a" :session nil))))))

  (testing "without a language model"
    (with-api nil #(is (= 404 (:status (% "cleanUp" "a"))))))

  (testing "for an unknown kind, an empty text or a very long one"
    (with-api (saying "a")
      (fn [rewrite]
        (is (= [400 400 400 200]
               (map :status [(rewrite "poem" "a") (rewrite "cleanUp" " \n") (rewrite "summary" (string/join (repeat 20001 "a"))) (rewrite "summary" (string/join (repeat 20000 "a")))]))))))

  (testing "when the model is away, answers something else, or breaks off, and the caller can try again"
    (doseq [answer [(constantly {:status 500}) (constantly {:status 200 :body "<html>"}) (constantly {:status 200 :body "{\"choices\": {\"a\": 1}}"})
                    (saying nil) (saying " ") (saying "Half a" :finish_reason "length")]]
      (with-api answer #(is (= 503 (:status (% "cleanUp" "a")))))))

  (testing "when the model refuses, and what it said stays here"
    (with-api (constantly {:status 401 :body "bad key hunter2"})
      (fn [rewrite]
        (let [response (rewrite "cleanUp" "a")]
          (is (= 502 (:status response)))
          (is (not (string/includes? (pr-str response) "hunter2"))))))))
