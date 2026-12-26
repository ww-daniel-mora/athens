(ns athens.self-hosted.core-test
  (:require
    [athens.self-hosted.core    :as core]
    [athens.self-hosted.fluree  :as fluree]
    [clojure.string             :as string]
    [clojure.test               :refer [deftest is testing]]
    [com.stuartsierra.component :as component]))


(defrecord ^:private Broken
  [config failure]

  component/Lifecycle

  (start [_] (throw failure))


  (stop [this] this))


(defn- said
  [failure]
  (try
    (component/start (component/system-map :config {:config {:token "hush"}}
                                           :op-log (component/using (map->Broken {:failure failure}) [:config])))
    (catch Exception ex
      (is (string/includes? (pr-str (ex-data ex)) "hush") "the exception itself does hold secrets")
      (#'core/why ex))))


(deftest a-failed-start-is-explained-without-secrets
  (testing "a message of Athens is shown"
    (is (= "op-log: clojure.lang.ExceptionInfo, not finished" (said (ex-info "not finished" {})))))
  (testing "such as the most likely mistake"
    (is (string/includes? (said (try (fluree/connect {:url "fluree:8090"}) (catch Exception ex ex))) "has to start with http://")))
  (testing "one of a library can quote what it was given"
    (is (= "op-log: java.lang.IllegalArgumentException" (said (try (java.net.URI/create "bad token hush") (catch Exception ex ex)))))))
