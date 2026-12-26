(ns athens.api-test
  "What the `:api` effect promises."
  (:require
    [athens.api]
    [cljs-http.client :as http]
    [cljs.core.async :as async]
    [clojure.test :refer [async deftest is testing]]
    [re-frame.core :as rf]
    [re-frame.registrar :as registrar]))


(defn- ask
  "Asks, answers the requests with `answers` one after the other, and calls `check`
  with the requests and the event that came of it."
  [ask answers check]
  (let [real     http/request
        requests (atom [])
        event    (async/promise-chan)]
    (rf/reg-event-fx ::done (fn [_ [_ & args]] (async/put! event (vec args)) nil))
    (set! http/request (fn [request]
                         (swap! requests conj request)
                         (async/to-chan! [(nth answers (dec (count @requests)))])))
    ((registrar/get-handler :fx :api) (merge {:on-success [::done :success] :on-failure [::done :failure]} ask))
    (async/go
      (let [event (async/<! event)]
        (set! http/request real)
        (check @requests event)))))


(deftest one-thing
  (async done
         (ask {:method :patch :path "/users/u" :body {:display-name "Ann"}}
              [{:success true :status 200 :body {:uid "u" :displayName "Ann"}}]
              (fn [[{:keys [method url json-params headers]}] event]
                (testing "is asked for with public names, and comes back with those of the code"
                  (is (= [:patch "/api/v1/users/u" {:displayName "Ann"}] [method url json-params]))
                  (is (= [:success {:uid "u" :display-name "Ann"}] event)))
                (testing "is asked for in a way that another site cannot"
                  (is (contains? headers "X-Requested-With")))
                (done)))))


(deftest a-whole-list
  (async done
         (ask {:path "/users" :all? true :query {:role "admin"} :read :uid}
              [{:success true :status 200 :body {:data [{:uid "a"} {:uid "b"}] :meta {:nextCursor "more"}}}
               {:success true :status 200 :body {:data [{:uid "c"}] :meta {:nextCursor nil}}}]
              (fn [requests event]
                (testing "is asked for until its end"
                  (is (= [nil "more"] (map (comp :cursor :query-params) requests)))
                  (is (= ["admin" "admin"] (map (comp :role :query-params) requests))))
                (testing "comes as one, each item as `:read` makes it"
                  (is (= [:success ["a" "b" "c"]] event)))
                (done)))))


(deftest failures
  (async done
         (ask {:path "/users" :all? true}
              [{:success true :status 200 :body {:data [{:uid "a"}] :meta {:nextCursor "more"}}}
               {:success false :status 401 :body {:detail "Sign in first." :oidcEnabled true}}]
              (fn [_ event]
                (testing "in the middle of a list are failures, with what the server says"
                  (is (= [:failure {:status 401 :body {:detail "Sign in first." :oidc-enabled true}}] event)))
                (ask {:path "/users"} [{:success false :status 0 :body ""}]
                     (fn [_ event]
                       (testing "to get an answer have no body"
                         (is (= [:failure {:status 0 :body nil}] event)))
                       (done)))))))
