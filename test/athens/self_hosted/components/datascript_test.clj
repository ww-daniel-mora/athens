(ns athens.self-hosted.components.datascript-test
  (:require
    [athens.common-db :as common-db]
    [athens.common-events.resolver.atomic :as atomic]
    [athens.self-hosted.components.datascript :as datascript]
    [athens.self-hosted.event-log :as event-log]
    [athens.self-hosted.web.persistence :as persistence]
    [clojure.test :refer [deftest is testing]]
    [com.stuartsierra.component :as component]
    [datascript.core :as d]))


(deftest stale-persisted-view-is-rebuilt-from-the-authoritative-log
  (let [persist-path       "/unused/test/persist"
        persisted-id      (random-uuid)
        durable-id        (random-uuid)
        persisted-db      @(common-db/create-conn)
        durable-event     {:event/id durable-id}
        event-requests    (atom [])
        cleared-paths     (atom [])
        reset-dbs         (atom [])
        resolved-events   (atom [])
        saved-checkpoints (atom [])
        graph-health      (atom 0)]
    (with-redefs [persistence/load            (fn [_] [persisted-db persisted-id])
                  persistence/clear!          (fn [path] (swap! cleared-paths conj path))
                  persistence/save!           (fn [_ _ id] (swap! saved-checkpoints conj id))
                  persistence/throttled-save! (constantly nil)
                  event-log/events            (fn [_ & {:keys [since-event-id]}]
                                                (swap! event-requests conj since-event-id)
                                                (if since-event-id
                                                  (throw (ex-info "Cannot find starting id"
                                                                  {:event-log/error event-log/missing-starting-id-error
                                                                   :since-event-id  since-event-id}))
                                                  [[durable-id durable-event]]))
                  common-db/reset-conn!        (fn [_ db] (swap! reset-dbs conj db))
                  atomic/resolve-transact!     (fn [_ event] (swap! resolved-events conj event))
                  common-db/health-check       (fn [_] (swap! graph-health inc))]
      (component/start
        (datascript/map->Datascript
          {:config {:config {:in-memory? false
                             :datascript {:persist-base-path persist-path}}}
           :fluree ::durable-log}))

      (testing "the missing checkpoint is tested before its cached graph is installed"
        (is (= [persisted-id nil] @event-requests))
        (is (empty? @reset-dbs)))
      (testing "the invalid view is removed and only durable events are replayed"
        (is (= [persist-path] @cleared-paths))
        (is (= [durable-event] @resolved-events))
        (is (= 1 @graph-health)))
      (testing "even a log below the normal checkpoint cadence stores the rebuilt view"
        (is (= [durable-id] @saved-checkpoints))))))


(deftest unexpected-resume-errors-remain-fatal
  (let [persisted-id (random-uuid)]
    (with-redefs [persistence/load (fn [_] [@(common-db/create-conn) persisted-id])
                  event-log/events (fn [& _]
                                     (throw (ex-info "transport failed"
                                                     {:event-log/error ::transport-failed})))]
      (is (thrown-with-msg?
            clojure.lang.ExceptionInfo
            #"transport failed"
            (component/start
              (datascript/map->Datascript
                {:config {:config {:in-memory? false
                                   :datascript {:persist-base-path "/unused/test/persist"}}}
                 :fluree ::durable-log})))))))


(deftest snapshot-with-identity-data-is-never-loaded
  (let [persisted-id  (random-uuid)
        old-db        (d/db-with @(common-db/create-conn) [{:user/uid "u1" :user/password-hash "argon2-hash"}])
        requested     (atom [])
        cleared-paths (atom [])]
    (with-redefs [persistence/load            (fn [_] [old-db persisted-id])
                  persistence/clear!          (fn [path] (swap! cleared-paths conj path))
                  event-log/events            (fn [_ & {:keys [since-event-id]}]
                                                (swap! requested conj since-event-id)
                                                [])
                  common-db/health-check      (constantly nil)]
      (let [{:keys [conn]} (component/start
                             (datascript/map->Datascript
                               {:config {:config {:in-memory? false
                                                  :datascript {:persist-base-path "/unused/test/persist"}}}
                                :fluree ::durable-log}))]
        (is (= [nil] @requested) "the log is replayed from its beginning")
        (is (= ["/unused/test/persist"] @cleared-paths))
        (is (empty? (filter (comp #{"user"} namespace :a) (d/datoms @conn :eavt))))))))
