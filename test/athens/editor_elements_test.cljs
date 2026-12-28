(ns athens.editor-elements-test
  (:require
    [athens.editor-elements :as editor-elements]
    [athens.lib.embeds.core :as embeds]
    [cljs.test :refer [deftest is testing]]))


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
