(ns athens.features.pages.impl.node-page-test
  "What Enter and the arrow keys do in the title of a page."
  (:require
    [athens.features.editor.core :as editor]
    [athens.features.pages.impl.node-page :as node-page]
    [cljs.test                    :refer-macros [deftest is testing]]
    [re-frame.core                :as rf])
  (:import
    (goog.events
      KeyCodes)))


(defn- in-page
  "Calls `f` with a focusable title of a page of the class `page`, that holds `value`
  with the caret at `caret`, and returns what the key handler asked for."
  [page value caret f]
  (let [el    (js/document.createElement "div")
        title (js/document.createElement "textarea")
        asked (atom [])]
    (set! (.-className el) page)
    (.appendChild el title)
    (js/document.body.appendChild el)
    (set! (.-value title) value)
    (.setSelectionRange title caret caret)
    (try
      (with-redefs [rf/dispatch      (fn [event] (swap! asked conj (vec (take 2 event))))
                    editor/split!    (fn [split] (swap! asked conj [:split split]))
                    editor/add-child! (fn [uid] (swap! asked conj [:add-child uid]))]
        (f title))
      @asked
      (finally
        (.remove el)))))


(defn- key!
  [key-code title]
  #js {:key "x" :keyCode key-code :target title :shiftKey false :preventDefault (fn [])})


(defn- arrow
  [key-code caret]
  (in-page "node-page" "Title" caret
           #(node-page/handle-page-arrow-key (key! key-code %) "page00001" (atom {:caret-position {:top 1 :height 100000}}))))


(deftest the-arrows-of-a-title
  (testing "leave the title at its ends"
    (is (= [[:up "page00001"]] (arrow KeyCodes.LEFT 0)))
    (is (= [[:down "page00001"]] (arrow KeyCodes.RIGHT 5))))
  (testing "move in the text elsewhere"
    (is (= [] (arrow KeyCodes.LEFT 2)))
    (is (= [] (arrow KeyCodes.RIGHT 2)))))


(deftest enter-in-a-title
  (testing "splits the title of a zoomed block at the caret"
    (is (= [[:split {:uid "page00001" :value "Title" :index 2 :relation :first}]]
           (in-page "block-page" "Title" 2 #(node-page/handle-enter (key! KeyCodes.ENTER %) "page00001" nil [])))))
  (testing "gives an empty page a block, and otherwise goes down"
    (is (= [[:add-child "page00001"]]
           (in-page "node-page" "Title" 5 #(node-page/handle-enter (key! KeyCodes.ENTER %) "page00001" nil []))))
    (is (= [[:down "page00001"]]
           (in-page "node-page" "Title" 5 #(node-page/handle-enter (key! KeyCodes.ENTER %) "page00001" nil [:a]))))))
