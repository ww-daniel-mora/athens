(ns athens.self-hosted.web.api-v1.suggested-pages-test
  (:require
    [athens.common-db                             :as common-db]
    [athens.common-events                         :as common-events]
    [athens.common-events.graph.atomic            :as atomic-ops]
    [athens.common-events.resolver.atomic         :as resolver]
    [athens.self-hosted.op-log-test-helpers       :as op-log-helpers]
    [athens.self-hosted.secure-store-test-helpers :as helpers]
    [athens.self-hosted.web.api-v1                :as api-v1]
    [clojure.data.json                            :as json]
    [clojure.string                               :as string]
    [clojure.test                                 :refer [deftest is testing]]
    [org.httpkit.server                           :as http]))


(def ^:private note "The heat pump of Ann Lee is on Plex.")


(defn- suggested
  "The response for `text` in a graph that has the page Plex, when the language model
  answers with `(model body)`. There is none when that is nil."
  [model & {:keys [text session on?] :or {on? true text note session {:user/uid "ann"}}}]
  (helpers/with-store
    (fn [store]
      (helpers/insert-account! store {:uid "ann" :email "ann@example.com" :display-name "Ann"})
      (let [server (when model
                     (http/run-server (fn [{:keys [uri body]}]
                                        (model (assoc (json/read-str (slurp body) :key-fn keyword) :uri uri)))
                                      {:port 0 :legacy-return-value? false :ip "127.0.0.1"}))
            config {:config {:in-memory?       true
                             :language-model {:url   (when server (str "http://127.0.0.1:" (http/server-port server) "/v1"))
                                              :model "finder"
                                              :page-suggestions? on?}}}
            conn   (common-db/create-conn)]
        (resolver/resolve-transact! conn (common-events/build-atomic-event (atomic-ops/make-page-new-op "Plex")))
        (try
          ((api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) config nil store nil)
           {:request-method :post :uri "/api/v1/suggested-pages" :session session :body-params {:text text}})
          (finally (some-> server http/server-stop! deref)))))))


(defn- saying
  [text & {:as more}]
  (constantly {:status 200 :body (json/write-str {:choices [(merge {:message {:role "assistant" :content text}} more)]})}))


(def ^:private both
  [200 {:pages [{:title "Heat pump" :start 4 :end 13} {:title "Ann Lee" :start 17 :end 24}]}])


(deftest new-pages
  (testing "are what the model names, without pages that are there and what the text does not say"
    (is (= both ((juxt :status :body) (suggested (saying "{\"pages\": [\"heat pump\", \"Ann Lee\", \"Plex\", \"Ada Lovelace\"]}"))))))

  (testing "are found in thoughts, a fence and more words, and when some are no text"
    (is (= both ((juxt :status :body)
                 (suggested (saying "<think>{Hm}</think>Here:\n```json\n{\"pages\": [\"heat pump\", 7, null, \"Ann Lee\"]}\n```"))))))

  (testing "can be none"
    (is (= [200 {:pages []}] ((juxt :status :body) (suggested (saying "{\"pages\": []}"))))))

  (testing "are asked for with the text as one note"
    (let [asked (atom nil)]
      (suggested (fn [body] (reset! asked body) ((saying "{\"pages\": []}") body)))
      (is (= ["/v1/chat/completions" "finder" ["system" "user"] (str "<note>\n" note "\n</note>")]
             ((juxt :uri :model #(map :role (:messages %)) #(:content (last (:messages %)))) @asked))))))


(deftest no-answer
  (testing "without an account"
    (is (= 401 (:status (suggested (saying "{\"pages\": []}") :session nil)))))

  (testing "without a language model, or with one that is not for this"
    (is (= 404 (:status (suggested nil))))
    (is (= 404 (:status (suggested (saying "{\"pages\": []}") :on? false)))))

  (testing "for no text or a very long one"
    (is (= [400 400] (map #(:status (suggested (saying "{\"pages\": []}") :text %)) ["" (string/join (repeat 20001 "a"))]))))

  (testing "when the model is away, says something else, or breaks off, and the caller can try again"
    (doseq [answer [(constantly {:status 500}) (saying "Ann Lee") (saying "{Ann Lee}") (saying "{\"pages\": \"Ann Lee\"}")
                    (saying "{\"pages\": []}" :finish_reason "length")]]
      (is (= 503 (:status (suggested answer))))))

  (testing "when the model refuses, and what it said stays here"
    (let [response (suggested (constantly {:status 401 :body "bad key hunter2"}))]
      (is (= 502 (:status response)))
      (is (not (string/includes? (pr-str response) "hunter2"))))))
