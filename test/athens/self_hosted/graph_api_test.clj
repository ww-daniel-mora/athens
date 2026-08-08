(ns athens.self-hosted.graph-api-test
  (:require
    [athens.common-db                  :as common-db]
    [athens.common-events.graph.atomic :as atomic-graph-ops]
    [athens.common-events.graph.ops    :as graph-ops]
    [athens.common.utils               :as common.utils]
    [athens.self-hosted.graph-api      :as graph-api]
    [clojure.test                      :as t :refer [deftest is testing]]
    [datascript.core                   :as d]))


(def ^:private in-memory-config
  {:config {:in-memory? true}})


(defn- new-api
  [conn]
  (graph-api/new-graph-api {:conn conn} nil in-memory-config))


(deftest submit-op!-role-gates-user-ops
  (testing "submit-op! rejects a :member sender's :user/update-role attempt before
            it ever reaches exec!, and accepts the identical op for an :admin
            sender - the exact self-promotion gap a generic op-submission
            endpoint would otherwise introduce"
    (let [conn   (common-db/create-conn)
          api    (new-api conn)
          member {:user/uid "member-uid" :user/role :member}
          admin  {:user/uid "admin-uid" :user/role :admin}]
      (d/transact! conn [{:user/uid "member-uid" :user/email "m@example.com"
                          :user/display-name "Member" :user/role :member :user/status :active}
                         {:user/uid "admin-uid" :user/email "a@example.com"
                          :user/display-name "Admin" :user/role :admin :user/status :active}])

      (testing "member self-promoting to admin is rejected, role unchanged"
        (let [result (graph-api/submit-op! api member
                       (atomic-graph-ops/make-user-update-role-op "member-uid" :admin))]
          (is (= :rejected (:event/status result)))
          (is (= :role-not-permitted (get-in result [:reject/data :auth-error])))
          (is (= :member (:user/role (d/entity @conn [:user/uid "member-uid"]))))))

      (testing "admin performing the same op succeeds"
        (let [result (graph-api/submit-op! api admin
                       (atomic-graph-ops/make-user-update-role-op "member-uid" :admin))]
          (is (= :accepted (:event/status result)))
          (is (= :admin (:user/role (d/entity @conn [:user/uid "member-uid"])))))))))


(deftest submit-op!-allows-content-ops-for-any-active-account
  (testing "ordinary content ops need no special role - a :member sender can
            create/edit content exactly as today, submit-op! doesn't tighten
            anything for the content op types"
    (let [conn   (common-db/create-conn)
          api    (new-api conn)
          member {:user/uid "member-uid" :user/role :member}]
      (d/transact! conn [{:user/uid "member-uid" :user/email "m@example.com"
                          :user/display-name "Member" :user/role :member :user/status :active}])
      (let [result (graph-api/submit-op! api member (atomic-graph-ops/make-page-new-op "A New Page"))]
        (is (= :accepted (:event/status result)))
        (is (some? (common-db/e-by-av @conn :node/title "A New Page")))))))


(deftest read-and-list-reuse-common-db-directly
  (testing "read-page/read-block/list-pages are thin wrappers over already-existing,
            already-proven common-db functions - no new query logic"
    (let [conn   (common-db/create-conn)
          api    (new-api conn)
          admin  {:user/uid "admin-uid" :user/role :admin}
          block-uid (common.utils/gen-block-uid)]
      (d/transact! conn [{:user/uid "admin-uid" :user/email "a@example.com"
                          :user/display-name "Admin" :user/role :admin :user/status :active}])
      (graph-api/submit-op! api admin (atomic-graph-ops/make-page-new-op "Readable Page"))
      (graph-api/submit-op! api admin (graph-ops/build-block-new-op @conn block-uid
                                        {:relation :last :page/title "Readable Page"}))
      (graph-api/submit-op! api admin (graph-ops/build-block-save-op @conn block-uid "hello"))

      (testing "read-page returns the page's internal representation"
        (let [page (graph-api/read-page api "Readable Page")]
          (is (= "Readable Page" (:page/title page)))
          (is (= "hello" (-> page :block/children first :block/string)))))

      (testing "read-block returns the block's internal representation"
        (is (= "hello" (:block/string (graph-api/read-block api block-uid)))))

      (testing "list-pages includes the new page"
        (is (some #(= "Readable Page" (:node/title %)) (graph-api/list-pages api))))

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
      (d/transact! conn [{:user/uid "admin-uid" :user/email "a@example.com"
                          :user/display-name "Admin" :user/role :admin :user/status :active}])
      (graph-api/submit-op! api admin (atomic-graph-ops/make-page-new-op "Thread Page"))
      (graph-api/submit-op! api admin (graph-ops/build-block-new-op @conn parent-uid
                                        {:relation :last :page/title "Thread Page"}))
      (graph-api/submit-op! api admin (graph-ops/build-block-new-op @conn comment-uid
                                        {:relation :last :block/uid parent-uid}))
      (graph-api/submit-op! api admin (graph-ops/build-block-save-op @conn comment-uid "a real comment"))
      (graph-api/submit-op! api admin (graph-ops/build-block-new-op @conn prop-uid
                                        {:relation {:page/title ":entity/type"} :block/uid comment-uid}))
      (graph-api/submit-op! api admin (graph-ops/build-block-save-op @conn prop-uid "[[athens/comment]]"))

      (let [comments (graph-api/list-blocks-by-property api ":entity/type" "[[athens/comment]]")]
        (is (= 1 (count comments)))
        (is (= "a real comment" (:block/string (first comments)))))

      (testing "an unrelated property value finds nothing"
        (is (empty? (graph-api/list-blocks-by-property api ":entity/type" "[[athens/task]]")))))))
