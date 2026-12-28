(ns athens.features.outline.impl.block-menu-test
  "The entries of the menu of a block, with those that other features bring, and their order."
  (:require
    ["react-dom" :as react-dom]
    [athens.features.outline.core      :as outline]
    [athens.features.outline.impl.menu :as menu]
    [athens.features.outline.impl.tree :as blocks]
    [cljs.test                         :refer-macros [deftest is testing]]
    [reagent.core                      :as r]
    [reagent.dom.client                :as rdom]))


(defn- offered
  [uid selected comments?]
  (->> (blocks/block-menu (atom selected) uid {} comments? false false)
       (tree-seq coll? seq)
       (filter #(and (map? %) (:value %)))
       (mapv :value)))


(deftest the-menu-of-a-block
  (testing "has its own entries around those that others add"
    (let [saved @@#'menu/entries]
      (reset! @#'menu/entries {})
      (try
        (doseq [[id place value] [[:open :open "added-open"] [:end :end "added-end"]]]
          (outline/add-menu-items! {:id id :place place :items (fn [_] [:x {:value value}])}))
        (is (= ["open-block" "open-in-right-sidebar" "added-open" "copy-block-ref"
                "copy-unformatted-text" "added-end" "add-comment"]
               (offered "plain0001" #{} true)))
        (is (= ["open-in-right-sidebar" "added-open" "copy-block-ref" "copy-unformatted-text" "added-end"]
               (offered "plain0001" #{"plain0001" "ask000001"} false))
            "with several blocks selected none is opened")
        (finally
          (reset! @#'menu/entries saved))))))


(defn- drawn
  [place context]
  (->> (menu/items place context)
       (tree-seq coll? seq)
       (filter #(and (vector? %) (= :entry (first %))))
       (mapv second)))


(deftest the-entries-that-are-added
  (let [saved @@#'menu/entries]
    (reset! @#'menu/entries {})
    (try
      (let [entry (fn [id m] (outline/add-menu-items! (merge {:id id :items (fn [{:keys [uid several?]}] [:entry [id uid several?]])} m)))]
        (testing "go by rank and then by id"
          (entry :m {})
          (entry :z {:rank -1})
          (entry :a {})
          (entry :c {:rank 2})
          (entry :b {:rank 2})
          (entry :open {:place :open})
          (is (= [:z :a :m :b :c] (mapv first (drawn :end {:uid "u" :several? false})))))
        (testing "are in the place they name"
          (is (= [:open] (mapv first (drawn :open {:uid "u" :several? false})))))
        (testing "get the block and whether several are selected"
          (is (= [[:open "a0000001b" true]] (drawn :open {:uid "a0000001b" :several? true}))))
        (testing "replace one with the same id"
          (entry :open {:place :open :items (fn [_] [:entry :new])})
          (is (= [:new] (drawn :open {}))))
        (testing "draw nothing when they return nil"
          (entry :open {:place :open :items (fn [_] nil)})
          (is (= [] (drawn :open {})))))
      (finally
        (reset! @#'menu/entries saved)))))


(deftest an-entry-that-changes
  (let [saved  @@#'menu/entries
        label  (r/atom "Pin")
        el     (js/document.createElement "div")
        root   (rdom/create-root el)
        drawn! (fn []
                 (r/flush)
                 (.-textContent el))]
    (reset! @#'menu/entries {})
    (try
      (outline/add-menu-items! {:id ::pin :items (fn [_] [:span @label])})
      (js/document.body.appendChild el)
      (react-dom/flushSync #(rdom/render root [(fn [] [:div (menu/items :end {})])]))
      (testing "is drawn anew when what it reads changes"
        (is (= "Pin" (drawn!)))
        (reset! label "Unpin")
        (is (= "Unpin" (drawn!))))
      (finally
        (rdom/unmount root)
        (.remove el)
        (reset! @#'menu/entries saved)))))
