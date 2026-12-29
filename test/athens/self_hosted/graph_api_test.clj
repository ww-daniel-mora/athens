(ns athens.self-hosted.graph-api-test
  (:require
    [athens.common-db                  :as common-db]
    [athens.common-events.graph.atomic :as atomic-graph-ops]
    [athens.common-events.graph.ops    :as graph-ops]
    [athens.common.utils               :as common.utils]
    [athens.self-hosted.graph-api      :as graph-api]
    [athens.self-hosted.op-log-test-helpers :as op-log-helpers]
    [athens.self-hosted.web.assets     :as web.assets]
    [clojure.test                      :as t :refer [deftest is testing]]
    [datascript.core                   :as d])
  (:import
    (java.nio.file
      Files)
    (java.nio.file.attribute
      FileAttribute)))


(def ^:private in-memory-config
  {:config {:in-memory? true}})


(defn- test-asset-store
  []
  (web.assets/make-store
    {:backend :disk
     :disk    {:base-path (str (Files/createTempDirectory "athens-test-assets" (make-array FileAttribute 0)) "/")}}
    nil))


(defn- new-api
  [conn]
  (graph-api/new-graph-api {:conn conn} (op-log-helpers/new-op-log) in-memory-config (test-asset-store) nil))


(deftest submit-op!-allows-content-ops-for-any-active-account
  (testing "ordinary content ops need no special role - a :member sender can
            create/edit content exactly as today, submit-op! doesn't tighten
            anything for the content op types"
    (let [conn   (common-db/create-conn)
          api    (new-api conn)
          member {:user/uid "member-uid" :user/role :member}
          result (graph-api/submit-op! api member
                                       (atomic-graph-ops/make-page-new-op "A New Page"))]
      (is (= :accepted (:event/status result)))
      (is (some? (common-db/e-by-av @conn :node/title "A New Page"))))))


(deftest what-is-not-there-is-no-centre
  (let [conn (common-db/create-conn)
        api  (new-api conn)]
    (d/transact! conn [{:block/uid "p" :node/title "Page"} {:block/uid "lost" :block/string "on no page"}])
    (is (= [:page nil nil] (map #(graph-api/kind-of api %) ["p" "lost" "none"])))
    (testing "so a page that goes between two looks is no empty list"
      (is (= [nil nil nil]
             [(graph-api/blocks-near api [:node/title "Gone"] {} {} nil 10)
              (graph-api/list-pages api {:near "Gone"} nil 10)
              (graph-api/list-links api {:near "Gone"} nil 10)])))))


(deftest pages-and-blocks-are-read-flat
  (testing "read-page, read-block and list-pages give what is there without what is under it"
    (let [conn   (common-db/create-conn)
          api    (new-api conn)
          admin  {:user/uid "admin-uid" :user/role :admin}
          block-uid (common.utils/gen-block-uid)]
      (graph-api/submit-op! api admin (atomic-graph-ops/make-page-new-op "Readable Page"))
      (graph-api/submit-op! api admin (graph-ops/build-block-new-op @conn block-uid
                                                                    {:relation :last :page/title "Readable Page"}))
      (graph-api/submit-op! api admin (graph-ops/build-block-save-op @conn block-uid "hello"))

      (testing "read-page returns the page and how much is on it"
        (let [page (graph-api/read-page api "Readable Page")]
          (is (= "Readable Page" (:page/title page)))
          (is (= 1 (:page/child-count page)))
          (is (nil? (:block/children page)))))

      (testing "read-block returns the block and where it is"
        (is (= ["hello" "Readable Page"]
               ((juxt :block/string (comp :page/title :block/page)) (graph-api/read-block api block-uid)))))

      (testing "list-pages includes the new page"
        (is (some #(= "Readable Page" (:page/title %)) (graph-api/list-pages api {} nil 10))))

      (testing "reading a nonexistent page/block returns nil, not an error"
        (is (nil? (graph-api/read-page api "Does Not Exist")))
        (is (nil? (graph-api/read-block api "nonexistent-uid")))))))


(deftest list-blocks-by-property-finds-comment-shaped-blocks
  (testing "list-blocks-by-property is the generic primitive comments/reactions/tasks
            listing is meant to be built from - proven here against the exact
            :entity/type marker comment-authorized? already uses to recognize a
            comment block"
    (let [conn   (common-db/create-conn)
          api    (new-api conn)
          admin  {:user/uid "admin-uid" :user/role :admin}
          parent-uid  (common.utils/gen-block-uid)
          comment-uid (common.utils/gen-block-uid)
          prop-uid    (common.utils/gen-block-uid)]
      (graph-api/submit-op! api admin (atomic-graph-ops/make-page-new-op "Thread Page"))
      (graph-api/submit-op! api admin (graph-ops/build-block-new-op @conn parent-uid
                                                                    {:relation :last :page/title "Thread Page"}))
      (graph-api/submit-op! api admin (graph-ops/build-block-new-op @conn comment-uid
                                                                    {:relation :last :block/uid parent-uid}))
      (graph-api/submit-op! api admin (graph-ops/build-block-save-op @conn comment-uid "a real comment"))
      (graph-api/submit-op! api admin (graph-ops/build-block-new-op @conn prop-uid
                                                                    {:relation {:page/title ":entity/type"} :block/uid comment-uid}))
      (graph-api/submit-op! api admin (graph-ops/build-block-save-op @conn prop-uid "[[athens/comment]]"))

      (let [comments (graph-api/list-blocks-by-property api ":entity/type" "[[athens/comment]]" nil 10)]
        (is (= 1 (count comments)))
        (is (= "a real comment" (:block/string (first comments)))))

      (testing "an unrelated property value finds nothing"
        (is (empty? (graph-api/list-blocks-by-property api ":entity/type" "[[athens/task]]" nil 10)))))))
