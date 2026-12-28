(ns athens.features.outline.impl.context-menu-test
  (:require
    [athens.common-db                            :as common-db]
    [athens.db                                   :as db]
    [athens.features.graph.core                  :as graph]
    [athens.features.outline.impl.context-menu   :as context-menu]
    [athens.features.outline.impl.selection-subs :as select-subs]
    [athens.lib.embeds.core                      :as embeds]
    [athens.util                                 :as util]
    [cljs.test                                   :refer-macros [deftest is testing]]
    [datascript.core                             :as d]))


(defn- copied
  "The text that the menu item copies, for the block `uid` and the selected uids."
  [uid selected]
  (let [text  (atom nil)
        saved @db/dsdb]
    (d/reset-conn! db/dsdb @(common-db/create-conn))
    (d/transact! db/dsdb [{:block/uid "0a9f3c1e7" :block/string "tea"
                           :block/children [{:block/uid "1b8e4d2f6" :block/order 0 :block/string "milk"}]}])
    (try
      (with-redefs [select-subs/items-value (constantly selected)
                    util/copy-to-clipboard! #(reset! text %)
                    util/toast              (constantly nil)]
        (context-menu/handle-copy-unformatted uid))
      @text
      (finally
        (d/reset-conn! db/dsdb saved)))))


(deftest copy-unformatted
  (testing "copies the block alone when none is selected"
    (is (= "tea\n" (copied "0a9f3c1e7" []))))
  (testing "copies the selected blocks with all that is inside them"
    (is (= "tea\n    milk\n" (copied "1b8e4d2f6" ["0a9f3c1e7"]))))
  (testing "works inside an embed"
    (is (= "tea\n" (copied (embeds/inside "0a9f3c1e7" "2c7d5e3a5") []))
        "one block")
    (is (= "tea\n    milk\n" (copied "1b8e4d2f6" [(embeds/inside "0a9f3c1e7" "2c7d5e3a5")]))
        "a selection"))
  (testing "copies only when all of it came"
    (let [reads (atom nil), then (atom nil)]
      (with-redefs [graph/when-here! (fn [asked f _] (reset! reads asked) (reset! then f))]
        (is (nil? (copied "1b8e4d2f6" ["0a9f3c1e7"])))
        (is (= [[:tree "0a9f3c1e7"]] @reads))
        (is (fn? @then))
        (is (nil? (copied "1b8e4d2f6" [])))
        (is (= [[:heading "1b8e4d2f6"]] @reads)))))
  (testing "copies nothing when a part does not come"
    (with-redefs [graph/when-here! (fn [_ _ else] (else))]
      (is (nil? (copied "1b8e4d2f6" ["0a9f3c1e7"]))))))
