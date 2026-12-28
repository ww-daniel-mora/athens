(ns athens.features.properties.core-test
  (:require
    [athens.common-db :as common-db]
    [athens.common-events :as common-events]
    [athens.common-events.graph.composite :as composite]
    [athens.common-events.resolver.atomic :as resolver]
    [athens.common.utils :as common.utils]
    [athens.features.properties.core :as properties]
    [clojure.test :refer [deftest is testing]]
    [datascript.core :as d]))


(def ^:private graph
  "A block with two properties, one with a block under it, and a page with one property."
  [{:block/uid "a11ce5eed" :node/title "due"}
   {:block/uid "b0b5eed01" :node/title "due date"}
   {:block/uid      "9a9e00001"
    :node/title     "Trip plan"
    :block/children [{:block/uid "17ab10c42" :block/string "Pack" :block/order "a0"}]}
   {:block/uid         "7a9a55001"
    :block/string      "Fri 12"
    :block/key         [:node/title "due date"]
    :block/property-of [:block/uid "17ab10c42"]}
   {:block/uid      "7a9a55002"
    :block/string   "note under the date"
    :block/order    "a0"
    :block/_children [:block/uid "7a9a55001"]}
   {:block/uid         "7a9a55003"
    :block/string      "high"
    :block/key         [:node/title "due"]
    :block/property-of [:block/uid "9a9e00001"]}])


(defn- conn
  []
  (let [c (common-db/create-conn)]
    (doseq [tx graph]
      (d/transact! c [tx]))
    c))


(defn- make!
  "Makes a change, as a caller does."
  [c change]
  (resolver/resolve-transact!
    c (common-events/build-atomic-event
        (composite/make-consequence-op {:op/type :graph/update-in} change))))


(defn- properties-of
  "The text of each property of `uid`, by name."
  [c uid]
  (update-vals (:block/properties (common-db/get-block-document @c [:block/uid uid]))
               :block/string))


(defn- save-op
  [uid string]
  {:op/type :block/save :op/atomic? true :op/args {:block/uid uid :block/string string}})


(defn- new-op
  [uid position]
  {:op/type :block/new :op/atomic? true :op/args {:block/uid uid :block/position position}})


(defn- page-op
  [title]
  {:op/type :page/new :op/atomic? true :op/args {:page/title title}})


(defn- composite-op
  [op-type & ops]
  {:op/type         :composite/consequence
   :op/atomic?      false
   :op/trigger      {:op/type op-type}
   :op/consequences (vec ops)})


(deftest putting-a-property
  (testing "writes to the property that the block has, and adds no other"
    (let [c (conn)]
      (is (= [(save-op "7a9a55001" "Sat 13")]
             (properties/put @c "17ab10c42" "due date" "Sat 13")))
      (make! c (properties/put @c "17ab10c42" "due date" "Sat 13"))
      (is (= {"due date" "Sat 13"} (properties-of c "17ab10c42")))))

  (testing "adds the property when the block has none with exactly this name"
    (doseq [property ["due" "Due date" "due date 2"]]
      (with-redefs [common.utils/gen-block-uid (constantly "4ew000001")]
        (let [c      (conn)
              change (properties/put @c "17ab10c42" property "low")]
          (is (= (new-op "4ew000001" {:block/uid "17ab10c42" :relation {:page/title property}})
                 (first (cond->> change
                          (not= "due" property) (mapcat :op/consequences)
                          (not= "due" property) (filter #(= :block/new (:op/type %)))))))
          (is (= (save-op "4ew000001" "low") (last change)))
          (make! c change)
          (is (= {"due date" "Fri 12" property "low"} (properties-of c "17ab10c42")))))))

  (testing "adds it to a page too"
    (with-redefs [common.utils/gen-block-uid (constantly "4ew000001")]
      (let [c      (conn)
            change (properties/put @c "9a9e00001" "due date" "May")]
        (is (= [(new-op "4ew000001" {:page/title "Trip plan" :relation {:page/title "due date"}})
                (save-op "4ew000001" "May")]
               change))
        (make! c change)
        (is (= {"due" "high" "due date" "May"} (properties-of c "9a9e00001"))))))

  (testing "makes each page that is not there yet, for the name and for the links"
    (with-redefs [common.utils/gen-block-uid (constantly "4ew000001")]
      (let [c      (conn)
            change (properties/put @c "17ab10c42" "owner" "[[@Ann Lee]] and [[due]]")]
        (is (= [(composite-op :block/new
                              (page-op "owner")
                              (new-op "4ew000001" {:block/uid "17ab10c42" :relation {:page/title "owner"}}))
                (composite-op :block/save
                              (page-op "@Ann Lee")
                              (save-op "4ew000001" "[[@Ann Lee]] and [[due]]"))]
               change))
        (make! c change)
        (is (some? (common-db/get-page-uid @c "owner")))
        (is (some? (common-db/get-page-uid @c "@Ann Lee"))))))

  (testing "makes the page that a link needs for a property that the block has too"
    (let [c (conn)]
      (make! c (properties/put @c "17ab10c42" "due date" "[[@Ann Lee]]"))
      (is (some? (common-db/get-page-uid @c "@Ann Lee")))
      (is (= {"due date" "[[@Ann Lee]]"} (properties-of c "17ab10c42")))))

  (testing "takes an empty text as a value"
    (let [c (conn)]
      (make! c (properties/put @c "17ab10c42" "due date" ""))
      (is (= {"due date" ""} (properties-of c "17ab10c42")))))

  (testing "is an empty change for nil, whether the block has the property or not"
    (let [c (conn)]
      (is (= [] (properties/put @c "17ab10c42" "due date" nil)))
      (is (= [] (properties/put @c "17ab10c42" "owner" nil)))))

  (testing "gives a change that cannot be made for a block that is not there"
    (let [c (conn)]
      (is (thrown? #?(:clj Exception :cljs js/Error)
            (make! c (properties/put @c "000000bad" "due date" "x")))))))


(deftest clearing-a-property
  (testing "removes the property and all that is under it, and no other"
    (let [c (conn)]
      (is (= [{:op/type :block/remove :op/atomic? true :op/args {:block/uid "7a9a55001"}}]
             (properties/clear @c "17ab10c42" "due date")))
      (make! c (properties/clear @c "17ab10c42" "due date"))
      (is (= {} (properties-of c "17ab10c42")))
      (is (nil? (d/entity @c [:block/uid "7a9a55002"])))
      (is (= {"due" "high"} (properties-of c "9a9e00001")))))

  (testing "removes a property with an empty text"
    (let [c (conn)]
      (make! c (properties/put @c "17ab10c42" "due date" ""))
      (make! c (properties/clear @c "17ab10c42" "due date"))
      (is (= {} (properties-of c "17ab10c42")))))

  (testing "removes the property of a page"
    (let [c (conn)]
      (make! c (properties/clear @c "9a9e00001" "due"))
      (is (= {} (properties-of c "9a9e00001")))))

  (testing "is an empty change when there is no such property or block"
    (let [c (conn)]
      (doseq [[uid property] [["17ab10c42" "due"]
                              ["17ab10c42" "Due date"]
                              ["9a9e00001" "due date"]
                              ["000000bad" "due date"]
                              [nil "due date"]]]
        (is (= [] (properties/clear @c uid property))
            (pr-str uid property))))))


(deftest joining-changes
  (testing "makes the changes of two properties in one step"
    (let [c (conn)]
      (make! c (concat (properties/clear @c "17ab10c42" "due date")
                       (properties/put @c "17ab10c42" "due" "soon")))
      (is (= {"due" "soon"} (properties-of c "17ab10c42"))))))
