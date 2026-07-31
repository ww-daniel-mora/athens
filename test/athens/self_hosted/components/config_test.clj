(ns athens.self-hosted.components.config-test
  (:require
    [athens.self-hosted.components.config :as config]
    [clojure.edn                          :as edn]
    [clojure.java.io                      :as io]
    [clojure.test                         :as t :refer [deftest is testing]]
    [com.stuartsierra.component           :as component]
    [config.core                          :as cfg]))


(defn- with-system-properties
  "Sets `props` (a map of property name -> string value) for the duration of
  `f`, restoring the previous values (or clearing them) afterwards."
  [props f]
  (let [previous (into {} (map (fn [[k _]] [k (System/getProperty k)])) props)]
    (try
      (doseq [[k v] props] (System/setProperty k v))
      (f)
      (finally
        (doseq [[k v] previous]
          (if v
            (System/setProperty k v)
            (System/clearProperty k)))))))


(deftest config-default-edn-loads
  (testing "config.default.edn parses and has the expected top-level shape"
    (let [default-config (-> "config.default.edn" io/resource slurp edn/read-string)]
      (is (map? default-config))
      (is (= 3010 (get-in default-config [:http :port])))
      (is (= ["http://fluree:8090"] (get-in default-config [:fluree :servers])))
      (is (= "/srv/athens/datascript/persist/" (get-in default-config [:datascript :persist-base-path])))
      (is (false? (:in-memory? default-config))))))


(deftest config-merge-precedence
  (testing "CONFIG_EDN overrides config, which overrides default-config"
    (let [default-config {:http {:port 3010} :in-memory? false :password nil}
          config         {:in-memory? true}
          config-edn     {:http {:port 4000}}
          merged         (cfg/merge-maps default-config config config-edn)]
      ;; config-edn wins over both default and config for :http/:port.
      (is (= 4000 (get-in merged [:http :port])))
      ;; config (with no config-edn override) wins over default for :in-memory?.
      (is (true? (:in-memory? merged)))
      ;; Untouched default keys are preserved.
      (is (nil? (:password merged)))))

  (testing "deep-merges nested maps rather than replacing them wholesale"
    (let [default-config {:fluree {:servers ["http://fluree:8090"]} :http {:port 3010}}
          config-edn     {:http {:port 4000}}
          merged         (cfg/merge-maps default-config {} config-edn)]
      ;; :fluree is untouched by the :http-only override.
      (is (= ["http://fluree:8090"] (get-in merged [:fluree :servers])))
      (is (= 4000 (get-in merged [:http :port]))))))


(deftest in-memory-requires-athens-debug
  (testing "in-memory? true via CONFIG_EDN, without ATHENS_DEBUG, is forced back to false"
    (with-system-properties
      {"CONFIG_EDN" "{:in-memory? true}"}
      (fn []
        (let [started (component/start (config/new-config))]
          (is (false? (-> started :config :in-memory?)))))))

  (testing "in-memory? true via CONFIG_EDN, with ATHENS_DEBUG=true, is honored"
    (with-system-properties
      {"CONFIG_EDN" "{:in-memory? true}" "ATHENS_DEBUG" "true"}
      (fn []
        (let [started (component/start (config/new-config))]
          (is (true? (-> started :config :in-memory?))))))))
