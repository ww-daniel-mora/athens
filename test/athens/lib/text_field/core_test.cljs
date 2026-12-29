(ns athens.lib.text-field.core-test
  (:require
    ["react-dom"                     :refer [flushSync]]
    [athens.lib.editor-elements.core :as editor-elements]
    [athens.lib.text-field.core      :as text-field]
    [cljs.test                       :refer-macros [deftest is testing]]
    [reagent.dom.client              :as rdom]))


(deftest growing
  (let [element   (atom nil)
        seen      (atom nil)
        container (js/document.createElement "div")
        root      (do (js/document.body.appendChild container)
                      (rdom/create-root container))]
    (try
      (flushSync #(rdom/render root [text-field/growing {:id            (editor-elements/editor-id "x")
                                                         :default-value "Title"
                                                         :element       element
                                                         :on-focus      (fn [_] (reset! seen :focus))}]))
      (testing "takes kebab-case props, and holds the element while it is on screen"
        (is (identical? (.querySelector container "textarea") @element))
        (is (= "Title" (some-> @element .-value)))
        (some-> @element .focus)
        (is (= :focus @seen)))
      (testing "is known by its id while it is on screen"
        (let [shown @element]
          (is (identical? shown (editor-elements/editor "x")))
          (is (nil? (editor-elements/editor "y")))))
      (testing "grows with its text"
        (let [height #(.-offsetHeight @element)
              one    (height)]
          (flushSync #(rdom/render root [text-field/growing {:id (editor-elements/editor-id "x") :value "a\nb\nc" :element element :on-change identity}]))
          (is (< one (height)))))
      (finally
        (rdom/unmount root)
        (.remove container)))
    (testing "takes the element away when it leaves the screen"
      (is (nil? @element))
      (is (nil? (editor-elements/editor "x"))))))


(defn- with-field
  "Calls `f` with a `textarea` that holds abcdef, selected from 2 to 4."
  [f]
  (let [field (js/document.createElement "textarea")]
    (set! (.-value field) "abcdef")
    (js/document.body.appendChild field)
    (.setSelectionRange field 2 4)
    (try
      (f field)
      (finally (.remove field)))))


(deftest selected
  (testing "says what is selected, and what is before and after it"
    (with-field
      (fn [field]
        (is (= {:value "abcdef" :start 2 :end 4 :head "ab" :selection "cd" :tail "ef"}
               (text-field/selected field)))))))


(deftest key-down
  (testing "says what was pressed, which modifiers are down and what is selected"
    (with-field
      (fn [field]
        (is (= {:key "k" :key-code 75 :target field :value "abcdef" :start 2 :end 4 :head "ab" :selection "cd" :tail "ef"
                :shift true :meta false :ctrl true :alt false}
               (text-field/key-down #js {:key "k" :keyCode 75 :target field :shiftKey true :metaKey false :ctrlKey true :altKey false})))
        (is (= {:shift false :meta true :ctrl false :alt true}
               (select-keys (text-field/key-down #js {:key "k" :keyCode 75 :target field :shiftKey false :metaKey true :ctrlKey false :altKey true})
                            [:shift :meta :ctrl :alt])))
        (testing "and none for a character that AltGr writes, which Windows calls Ctrl and Alt"
          (doseq [[alt-gr? held] [[true {:ctrl false :alt false}] [false {:ctrl true :alt true}]]]
            (is (= held
                   (select-keys (text-field/key-down #js {:key "ż" :keyCode 90 :target field :shiftKey false :metaKey false :ctrlKey true :altKey true
                                                          :getModifierState #(and alt-gr? (= "AltGraph" %))})
                                [:ctrl :alt])))))))))


(deftest writes-with-alt-gr?
  (doseq [[ctrl alt alt-gr? writes?] [[true true true true] [true true false false] [false true true false] [true false true false]]]
    (is (= writes? (text-field/writes-with-alt-gr? #js {:ctrlKey ctrl :altKey alt :getModifierState #(and alt-gr? (= "AltGraph" %))})))))
