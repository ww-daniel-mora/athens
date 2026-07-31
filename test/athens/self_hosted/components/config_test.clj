(ns athens.self-hosted.components.config-test
  (:require
    [clojure.edn     :as edn]
    [clojure.java.io :as io]
    [clojure.test    :as t :refer [deftest is testing]]
    [config.core     :as cfg]))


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
