(ns athens.common-events.atomic-ops.asset-test
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.graph.atomic    :as atomic-graph-ops]
    [athens.common-events.resolver.atomic :as atomic-resolver]
    [clojure.test                         :as t :refer [deftest is testing]]
    [datascript.core                      :as d]))


(defn- resolve-transact-as!
  "Mirrors fixture.cljc's op-resolve-transact!, but also stamps a sender
  uid via add-user-uid first - needed here since :asset/create's own
  resolver derives :asset/uploader from the event's :event/user (see
  resolver/atomic.cljc), never from op/args, unlike fixture.cljc's plain
  variant which never stamps a sender at all."
  [conn op user-uid]
  (let [evt (cond-> (common-events/build-atomic-event op)
              user-uid (common-events/add-user-uid user-uid))]
    (atomic-resolver/resolve-transact! conn evt)))


(deftest asset-create-resolves-with-uploader-from-the-authenticated-event
  (testing "the resolved entity carries the hash/filename/content-type/size
            from op/args, and an :asset/uploader derived from the event's
            own server-stamped identity - never a client-supplied value,
            since the op itself carries no uploader field at all"
    (let [conn (common-db/create-conn)]
      (resolve-transact-as!
        conn
        (atomic-graph-ops/make-asset-create-op "deadbeef" "photo.png" "image/png" 42)
        "uploader-uid")
      (let [entity (d/entity @conn [:asset/hash "deadbeef"])]
        (is (some? entity))
        (is (= "photo.png" (:asset/filename entity)))
        (is (= "image/png" (:asset/content-type entity)))
        (is (= 42 (:asset/size entity)))
        (is (= "uploader-uid" (:asset/uploader entity)))
        (is (some? (:asset/created entity)))))))


(deftest asset-create-requires-an-authenticated-event
  (testing "an :asset/create event with no :event/user (never happens on the
            real upload path, which always stamps the session's own uid -
            see web/assets.clj's upload-handler) fails loudly rather than
            silently recording an unattributed asset"
    (let [conn (common-db/create-conn)]
      (is (thrown? #?(:clj clojure.lang.ExceptionInfo :cljs :default)
            (resolve-transact-as!
              conn
              (atomic-graph-ops/make-asset-create-op "deadbeef" "photo.png" "image/png" 42)
              nil))))))


(deftest re-creating-the-same-hash-upserts-not-duplicates
  (testing ":asset/hash is :db.unique/identity, so transacting the same hash
            twice merges into one entity rather than creating a second -
            matches the AssetStore's own content-addressed dedup"
    (let [conn (common-db/create-conn)]
      (resolve-transact-as!
        conn
        (atomic-graph-ops/make-asset-create-op "deadbeef" "photo.png" "image/png" 42)
        "uploader-uid")
      (resolve-transact-as!
        conn
        (atomic-graph-ops/make-asset-create-op "deadbeef" "photo-renamed.png" "image/png" 42)
        "uploader-uid")
      (is (= 1 (count (d/q '[:find [?e ...] :where [?e :asset/hash]] @conn))))
      (is (= "photo-renamed.png" (:asset/filename (d/entity @conn [:asset/hash "deadbeef"])))))))
