(ns athens.features.meaning.impl.texts-test
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.graph.atomic    :as atomic-ops]
    [athens.common-events.resolver.atomic :as resolver]
    [athens.features.meaning.impl.texts   :as texts]
    [clojure.string                       :as string]
    [clojure.test                         :refer [deftest is testing]]))


(defn- graph
  [& ops]
  (reduce (fn [db op] (:db (resolver/apply-event db (common-events/build-atomic-event op))))
          common-db/empty-db
          (flatten ops)))


(defn- block
  [uid position string]
  [(atomic-ops/make-block-new-op uid position) (atomic-ops/make-block-save-op uid string)])


(def ^:private trip {:page/title "Trip" :relation :last})


(deftest the-text-of-a-block
  (let [all (fn [& ops] (texts/all (graph (map atomic-ops/make-page-new-op ["Trip" "Status" ":entity/type" "athens/comment-thread/members" "athens/notification/type"]) ops)))]
    (testing "has the title of the page and the text of the block right above it"
      (is (= {"a" "Trip: When do we go?" "b" "Trip: When do we go?: On Tuesday" "c" "Trip: On Tuesday: Or not"}
             (all (block "a" trip "When do we go?")
                  (block "b" {:block/uid "a" :relation :last} "On Tuesday")
                  (block "c" {:block/uid "b" :relation :last} "Or not")))))

    (testing "has no brackets of links, and the text of a block that it refers to"
      (is (= "Trip: Ask Maria about Book the flat"
             (get (all (block "a" trip "Book the [[flat]]")
                       (block "b" trip "Ask [[Maria]] about ((a))"))
                  "b"))))

    (testing "is missing for a block that says nothing, but what is under it has one"
      (is (= {"b" "Trip: Tickets"}
             (all (block "a" trip " ")
                  (block "b" {:block/uid "a" :relation :last} "Tickets")))))

    (testing "is missing for what Athens writes in properties of its own, not for other values"
      (is (= {"a" "Trip: Pack" "c" "Trip: Pack: open" "d" "Trip: said this"}
             (all (block "a" trip "Pack")
                  (block "b" {:block/uid "a" :relation {:page/title ":entity/type"}} "[[athens/task]]")
                  (block "c" {:block/uid "a" :relation {:page/title "Status"}} "open")
                  (block "d" {:block/uid "b" :relation :last} "said this")))))

    (testing "is missing for what Athens keeps for programs, with all that is under it"
      (is (= {"a" "Trip: Pack"}
             (all (block "a" trip "Pack")
                  (block "b" {:block/uid "a" :relation {:page/title "athens/comment-thread/members"}} "x")
                  (block "c" {:block/uid "b" :relation :last} "[[@Ada]]")))))

    (testing "is missing for a notification"
      (is (= {"b" "Trip: You have 1 task"}
             (all (block "a" trip "Ada mentioned you in Pack")
                  (block "c" {:block/uid "a" :relation {:page/title "athens/notification/type"}} "mention")
                  (block "b" trip "You have 1 task")))))

    (testing "ends after 2000 characters, and what is above it after 200"
      (let [{:strs [a b]} (all (block "a" trip (string/join (repeat 3000 "x")))
                               (block "b" {:block/uid "a" :relation :last} "end"))]
        (is (= 2000 (count a)))
        (is (= (str "Trip: " (string/join (repeat 200 "x")) ": end") b))))

    (testing "never ends with half of a character"
      (let [{:strs [a]} (all (block "a" trip (str (string/join (repeat 1993 "x")) "🎲 and more")))]
        (is (= (str "Trip: " (string/join (repeat 1993 "x"))) a))))))
