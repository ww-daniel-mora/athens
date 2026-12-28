(ns athens.features.outline.impl.draft-test
  (:require
    [athens.features.outline.impl.draft :as draft]
    [cljs.test :refer [deftest is testing]]))


(defn- draft-after
  [state & strings]
  (:draft (reduce draft/graph-changed state strings)))


(deftest a-change-in-the-graph
  (testing "is taken by an editor without unsaved text"
    (is (= "theirs" (draft-after {:draft "a" :drawn "a"} "theirs"))))
  (testing "is not taken by an editor with unsaved text"
    (is (= "ab" (draft-after {:draft "ab" :drawn "a"} "theirs"))))
  (testing "is taken when the text was saved and the save was not drawn"
    (is (= "theirs" (draft-after {:draft "ab" :drawn "a" :sent "ab"} "theirs"))))
  (testing "is not taken when more was typed after the save"
    (is (= "abc" (draft-after {:draft "abc" :drawn "a" :sent "ab"} "ab" "theirs"))))
  (testing "is not taken when a text that was saved before is typed again"
    (let [state (draft/graph-changed {:draft "ab" :drawn "a" :sent "ab"} "ab and more")]
      (is (= "ab" (draft-after (assoc state :draft "ab") "ab and more, theirs"))))))
