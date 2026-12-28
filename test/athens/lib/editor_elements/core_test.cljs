(ns athens.lib.editor-elements.core-test
  "What `editor-elements` promises. Uses only its public functions."
  (:require
    [athens.lib.editor-elements.core :as editor-elements]
    [athens.lib.embeds.core          :as embeds]
    [cljs.test                       :refer [deftest is testing]]
    [reagent.core                    :as r]))


(defn- with-editors
  "Runs `f` with two textareas of one block, both on the page."
  [f]
  (let [make (fn []
               (let [element (js/document.createElement "textarea")]
                 (set! (.-id element) (editor-elements/editor-id "u"))
                 (.append js/document.body element)
                 element))
        a    (make)
        b    (make)]
    (try (f a b)
         (finally (.remove a) (.remove b)))))


(deftest a-block-open-in-two-places
  (with-editors
    (fn [a b]
      (let [a-gone! (editor-elements/register! (editor-elements/editor-id "u") a)
            b-gone! (editor-elements/register! (editor-elements/editor-id "u") b)]
        (testing "the editor is the one with focus, or else the last one"
          (is (identical? b (editor-elements/editor "u")))
          (.focus a)
          (is (identical? a (editor-elements/editor "u")))
          (.blur a))
        (testing "one that goes leaves the other"
          (b-gone!)
          (is (identical? a (editor-elements/editor "u"))))
        (testing "none is left when both are gone"
          (a-gone!)
          (is (nil? (editor-elements/editor "u"))))))))


(deftest a-block-in-an-embed
  (let [register! (fn [uid]
                    (let [element (js/document.createElement "textarea")]
                      [element (editor-elements/register! (editor-elements/editor-id uid) element)]))
        [_ own-gone!]          (register! "0a9f3c1e7")
        [_ other-gone!]        (register! (embeds/inside "1b8e4d2f6" "5e1"))]
    (testing "the block outside an embed, and another block in one, are not its editor"
      (is (nil? (editor-elements/embedded-editor "0a9f3c1e7"))))
    (let [[shown shown-gone!] (register! (embeds/inside "0a9f3c1e7" "6f2"))]
      (testing "its editor is found, whichever embed shows it"
        (is (identical? shown (editor-elements/embedded-editor "0a9f3c1e7"))))
      (testing "it is not found when that is gone"
        (shown-gone!)
        (is (nil? (editor-elements/embedded-editor "0a9f3c1e7")))))
    (own-gone!)
    (other-gone!)))


(defn- textarea
  "A textarea with this id, on the page, with `attributes` and `text`."
  [id attributes text]
  (let [element (js/document.createElement "textarea")]
    (set! (.-id element) id)
    (doseq [[k v] attributes]
      (.setAttribute element (name k) v))
    (set! (.-value element) text)
    (.append js/document.body element)
    element))


(deftest the-id-of-an-editor
  (testing "has the uid, so that each block has its own"
    (is (not= (editor-elements/editor-id "0a9f3c1e7") (editor-elements/editor-id "1b8e4d2f6")))
    (is (string? (editor-elements/editor-id "0a9f3c1e7"))))
  (testing "of a block in an embed differs from the id of the block outside"
    (is (not= (editor-elements/editor-id "0a9f3c1e7")
              (editor-elements/editor-id (embeds/inside "0a9f3c1e7" "6f2"))))))


(deftest asking-what-an-element-is
  (let [element  (textarea (editor-elements/editor-id "0a9f3c1e7") {} "")
        other    (textarea "search-input" {} "")
        nameless (js/document.createElement "div")]
    (testing "an element with the id of an editor is an editor"
      (is (true? (editor-elements/editor? element))))
    (testing "any other element is not"
      (is (false? (editor-elements/editor? other)))
      (is (false? (editor-elements/editor? nameless))))
    (testing "an element with the class of a block editor is a block editor"
      (is (false? (editor-elements/block-editor? element)))
      (.add (.-classList element) "other" editor-elements/block-editor-class)
      (is (true? (editor-elements/block-editor? element)))
      (is (false? (editor-elements/block-editor? other))))
    (.remove element)
    (.remove other)))


(deftest what-an-editor-does-with-tab-and-with-leaving
  (let [plain  (textarea (editor-elements/editor-id "0a9f3c1e7") {} "typed text")
        own    (textarea (editor-elements/editor-id "1b8e4d2f6") {editor-elements/own-tab-attribute "true"} "one")
        cancel (textarea (editor-elements/editor-id "2c7d5e3a5") {editor-elements/cancellable-attribute "true"} "two")]
    (testing "Tab moves the block unless the editor does something of its own with it"
      (is (true? (editor-elements/moves-with-tab? plain)))
      (is (false? (editor-elements/moves-with-tab? own)))
      (is (true? (editor-elements/moves-with-tab? cancel))))
    (testing "leaving drops the change only in an editor that submits"
      (is (false? (editor-elements/cancellable? plain)))
      (is (false? (editor-elements/cancellable? own)))
      (is (true? (editor-elements/cancellable? cancel))))
    (testing "the draft is the text, and nil for an editor that submits"
      (is (= "typed text" (editor-elements/draft plain)))
      (is (= "one" (editor-elements/draft own)))
      (is (nil? (editor-elements/draft cancel))))
    (run! #(.remove %) [plain own cancel])))


(deftest the-editor-with-focus
  (let [plain  (textarea (editor-elements/editor-id "0a9f3c1e7") {} "typed text")
        cancel (textarea (editor-elements/editor-id "2c7d5e3a5") {editor-elements/cancellable-attribute "true"} "two")
        other  (textarea "search-input" {} "query")]
    (testing "is nil when nothing or another element has focus"
      (.focus other)
      (is (nil? (editor-elements/focused)))
      (.blur other)
      (is (nil? (editor-elements/focused))))
    (testing "gives the uid and the draft"
      (.focus plain)
      (is (= ["0a9f3c1e7" "typed text"] (editor-elements/focused)))
      (.focus cancel)
      (is (= ["2c7d5e3a5" nil] (editor-elements/focused))))
    (run! #(.remove %) [plain cancel other])))


(deftest a-view-follows-the-editor
  (let [id      (editor-elements/editor-id "0a9f3c1e7")
        element (js/document.createElement "textarea")
        answers (atom [])
        view    (r/track! #(swap! answers conj (some? (editor-elements/editor "0a9f3c1e7"))))]
    (r/flush)
    (let [gone! (editor-elements/register! id element)]
      (r/flush)
      (gone!)
      (r/flush))
    (r/dispose! view)
    (testing "a view follows an editor that comes and goes"
      (is (= [false true false] @answers)))))


(deftest putting-a-text-in-an-editor
  (doseq [focused? [true false]
          :let [element (textarea "replace" {} "see the page on tea today")
                inputs  (atom 0)]]
    (.addEventListener element "input" #(swap! inputs inc))
    (when focused?
      (.focus element))
    (testing (if focused? "with focus" "without focus")
      (testing "takes the place of what was there, and the editor hears of it"
        (.setSelectionRange element 0 3)
        (editor-elements/replace! element 16 19 "[[Tea]]")
        (is (= "see the page on [[Tea]] today" (.-value element)))
        (is (pos? @inputs)))
      (testing "leaves a selection before it"
        (is (= [0 3] [(.-selectionStart element) (.-selectionEnd element)])))
      (testing "moves a caret after it along with its words"
        (.setSelectionRange element 24 24)
        (editor-elements/replace! element 16 23 "tea")
        (is (= "see the page on tea today" (.-value element)))
        (is (= [20 20] [(.-selectionStart element) (.-selectionEnd element)])))
      (testing "puts a caret inside it at its end"
        (.setSelectionRange element 17 17)
        (editor-elements/replace! element 16 19 "coffee")
        (is (= [22 22] [(.-selectionStart element) (.-selectionEnd element)])))
      (testing "leaves focus where it is"
        (is (= focused? (identical? element (.-activeElement js/document))))))
    (.remove element)))
