(ns athens.self-hosted.renaming-test
  "What happens in the graphs of a person who gets another name."
  (:require
    [athens.common-db                               :as common-db]
    [athens.common-events                           :as common-events]
    [athens.common-events.graph.atomic              :as atomic]
    [athens.features.accounts.core                  :as accounts]
    [athens.features.graph-access.core              :as graph-access]
    [athens.self-hosted.directory                   :as directory]
    [athens.self-hosted.op-log-test-helpers         :as op-log-helpers]
    [athens.self-hosted.renaming                    :as renaming]
    [athens.self-hosted.secure-store-test-helpers   :as helpers]
    [athens.self-hosted.web.datascript              :as web.datascript]
    [clojure.test                                   :refer [deftest is testing]]
    [datascript.core                                :as d])
  (:import
    (clojure.lang
      ExceptionInfo)))


(defn- graph-with
  "The parts of a graph in which `ops` were made."
  [& ops]
  (let [parts {:datascript {:conn (common-db/create-conn)} :op-log (op-log-helpers/new-op-log)}]
    (doseq [op ops]
      (is (= :accepted (:event/status (web.datascript/exec! (:datascript parts) (:op-log parts)
                                                            (common-events/build-atomic-event op))))))
    parts))


(defn- block
  [uid position string]
  [(atomic/make-block-new-op uid position) (atomic/make-block-save-op uid string)])


(defn- inbox
  "The page of a person with a notification in it, under the property `inbox`."
  [title uid text]
  (concat [(atomic/make-page-new-op title)
           (atomic/make-block-new-op uid {:page/title title :relation {:page/title "inbox"}})]
          (block (str uid "-1") {:block/uid uid :relation :first} text)))


(defn- uid-of
  [{{:keys [conn]} :datascript} title]
  (common-db/get-page-uid @conn title))


(defn- text-of
  [{{:keys [conn]} :datascript} uid]
  (:block/string (d/entity @conn [:block/uid uid])))


(defn- notifications
  "The texts under the property `inbox` of a page, in order."
  [{{:keys [conn]} :datascript} title]
  (let [uid (get-in (common-db/get-page @conn [:node/title title]) [:block/properties "inbox" :block/uid])]
    (mapv #(:block/string (d/entity @conn [:block/uid %])) (common-db/get-children-uids @conn [:block/uid uid]))))


(defn- with-ann
  "Calls `f` with a store, and with the account of Ann, who is in the first graph and in one
  of her own."
  [f]
  (helpers/with-store
    (fn [store]
      (helpers/bootstrap-admin! store)
      (let [ann (helpers/insert-account! store {:uid "ann" :email "ann@example.com" :display-name "Ann"})
            own (graph-access/make! store "ann" "athens" {:name "Diary" :color :red})]
        (f store (or (accounts/active store "ann") ann) (:graph/uid own))))))


(defn- rename!
  [store parts ann new-name]
  (renaming/rename! store (fn [graph _ledger] (get parts graph)) ann new-name
                    #(accounts/change! store "ann" "ann" {:display-name new-name})))


(deftest a-new-name
  (with-ann
    (fn [store ann own]
      (let [link  (concat [(atomic/make-page-new-op "Plans") (atomic/make-page-new-op "inbox")] (inbox "@Ann" "in" "for Ann")
                          (block "b1" {:page/title "Plans" :relation :first} "ask [[@Ann]]"))
            parts {"first" (apply graph-with link) own (apply graph-with link)}
            uid   (uid-of (parts own) "@Ann")
            shown (atom [])]
        (with-redefs [directory/show! (fn [graph people] (swap! shown conj [graph (set (map :user/display-name people))]))]
          (testing "returns what saving the name returns"
            (is (= "Anna" (:user/display-name (rename! store parts ann " Anna ")))))
          (testing "goes to the person's page in each of their graphs, with its content and the mentions of it"
            (doseq [graph (vals parts)]
              (is (nil? (uid-of graph "@Ann")))
              (is (= ["for Ann"] (notifications graph "@Anna")))
              (is (= "ask [[@Anna]]" (text-of graph "b1"))))
            (is (= uid (uid-of (parts own) "@Anna"))))
          (testing "is shown to everyone in those graphs"
            (is (= {"first" #{"Admin" "Anna"} own #{"Anna"}} (into {} @shown)))))))))


(deftest a-page-with-the-new-name-is-there
  (with-ann
    (fn [store ann own]
      (let [graph (apply graph-with (concat [(atomic/make-page-new-op "inbox")]
                                            (inbox "@Ann" "in" "for Ann")
                                            (block "b1" {:page/title "@Ann" :relation :last} "about Ann")
                                            (inbox "@Anna" "in2" "for Anna")
                                            (block "b2" {:page/title "@Anna" :relation :last} "about Anna")))]
        (rename! store {"first" (graph-with) own graph} ann "Anna")
        (testing "becomes one with the old page, and nothing of either is lost"
          (is (nil? (uid-of graph "@Ann")))
          (is (= ["for Anna" "for Ann"] (notifications graph "@Anna")))
          (is (= ["about Anna" "about Ann"]
                 (->> (common-db/get-page @(:conn (:datascript graph)) [:node/title "@Anna"])
                      :block/children (sort-by :block/order) (mapv #(text-of graph (:block/uid %)))))))))))


(deftest a-page-that-someone-else-uses-stays
  (doseq [[other why] {"Ann" "the old name" "Anna" "the new name"}]
    (testing (str "someone else in the graph has " why)
      (with-ann
        (fn [store ann own]
          (helpers/insert-account! store {:uid "other" :email "other@example.com" :display-name other})
          (let [shared (graph-with (atomic/make-page-new-op "@Ann"))
                mine   (graph-with (atomic/make-page-new-op "@Ann"))]
            (rename! store {"first" shared own mine} ann "Anna")
            (is (some? (uid-of shared "@Ann")))
            (is (nil? (uid-of shared "@Anna")))
            (testing "and in the other graph it goes along"
              (is (some? (uid-of mine "@Anna"))))
            (is (= "Anna" (:user/display-name (accounts/active store "ann"))))))))))


(deftest nothing-to-move
  (with-ann
    (fn [store ann own]
      (let [graph (graph-with)]
        (testing "makes no page for who has none"
          (rename! store {"first" graph own graph} ann "Anna")
          (is (nil? (uid-of graph "@Anna")))
          (is (= "Anna" (:user/display-name (accounts/active store "ann")))))))))


(deftest while-a-graph-does-not-answer
  (with-ann
    (fn [store ann own]
      (let [parts {"first" (graph-with (atomic/make-page-new-op "@Ann")) own (graph-with (atomic/make-page-new-op "@Ann"))}
            exec! web.datascript/exec!]
        (testing "the name stays"
          (with-redefs [web.datascript/exec! (fn [datascript & more]
                                               (if (= datascript (:datascript (parts own)))
                                                 (throw (ex-info "Fluree did not answer" {:type :fluree/unanswered}))
                                                 (apply exec! datascript more)))]
            (is (thrown? ExceptionInfo (rename! store parts ann "Anna"))))
          (is (= "Ann" (:user/display-name (accounts/active store "ann")))))
        (testing "and the next try does what is left"
          (rename! store parts ann "Anna")
          (is (= "Anna" (:user/display-name (accounts/active store "ann"))))
          (doseq [graph (vals parts)]
            (is (some? (uid-of graph "@Anna")))
            (is (nil? (uid-of graph "@Ann")))))))))
