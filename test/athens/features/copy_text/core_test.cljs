(ns athens.features.copy-text.core-test
  "What copied text promises. Uses only its public functions."
  (:require
    [athens.common-db                 :as common-db]
    [athens.db                        :as db]
    [athens.features.copy-text.core   :as copy-text]
    [athens.lib.embeds.core           :as embeds]
    [cljs.test                        :refer-macros [deftest is testing use-fixtures]]
    [datascript.core                  :as d]))


(def ^:private saved-graph (atom nil))


;; The blocks are stored in another order than the outline has them.
(def ^:private graph
  [{:block/uid "page-red" :node/title "Red"}
   {:block/uid "apple" :block/order 0 :block/string "Apple [[Fruit]]"
    :block/children [{:block/uid "core" :block/order 1 :block/string "Core"}
                     {:block/uid "skin" :block/order 0 :block/string "Skin of [[Fruit]]"
                      :block/children [{:block/uid "wax" :block/order 0 :block/string "Wax"}]}]}
   {:block/uid "plum" :block/order 1 :block/string "Plum\nand its stone"}
   {:block/uid "colour-key" :node/title "colour"}
   {:block/uid "colour-of-apple" :block/string "green"
    :block/key [:block/uid "colour-key"] :block/property-of [:block/uid "apple"]}
   {:block/uid "shade-of-core" :block/string "pale"
    :block/key [:block/uid "colour-key"] :block/property-of [:block/uid "core"]}
   {:block/uid "quince" :block/string "the [[Quince]]"}
   {:block/uid "mulberry" :block/string "a mulberry"}
   {:block/uid "citing" :block/string "see ((quince)) and ((quince))"}
   {:block/uid "priced" :block/string "costs $$ $& $1"}
   {:block/uid "citing-price" :block/string "it ((priced))"}])


(use-fixtures :each
  {:before (fn []
             (reset! saved-graph @db/dsdb)
             (d/reset-conn! db/dsdb @(common-db/create-conn))
             (d/transact! db/dsdb graph))
   :after  (fn []
             (d/reset-conn! db/dsdb @saved-graph))})


(defn- write!
  "Adds a block with this text and returns its uid."
  [text]
  (let [uid (str "uid-" (random-uuid))]
    (d/transact! db/dsdb [{:block/uid uid :block/string text}])
    uid))


(defn- markdown-of
  [text]
  (copy-text/markdown [(write! text)]))


(defn- plain-of
  [text]
  (copy-text/plain [(write! text)]))


(def ^:private not-blocks
  {"an unknown uid"          "no-such-uid"
   "the uid of a page"       "page-red"
   "the uid inside an embed" (embeds/inside "apple" "1")
   "a nil uid"               nil})


(deftest markdown-of-blocks
  (testing "is a list, and each block ends with a line break"
    (is (= "- Core\n" (copy-text/markdown ["core"]))))
  (testing "takes the blocks in the order of the uids"
    (is (= "- Core\n- Wax\n" (copy-text/markdown ["core" "wax"])))
    (is (= "- Wax\n- Core\n" (copy-text/markdown ["wax" "core"]))))
  (testing "has all that is inside them, in the order of the outline, four spaces for each level"
    (is (= (str "- Apple [[Fruit]]\n"
                "    - Skin of [[Fruit]]\n"
                "        - Wax\n"
                "    - Core\n"
                "- Core\n")
           (copy-text/markdown ["apple" "core"]))))
  (testing "keeps a line break inside a text, with no spaces after it"
    (is (= "- Plum\nand its stone\n" (copy-text/markdown ["plum"]))))
  (testing "leaves properties out, also those of the blocks inside"
    (is (= "- Apple [[Fruit]]\n    - Skin of [[Fruit]]\n        - Wax\n    - Core\n"
           (copy-text/markdown ["apple"]))))
  (testing "keeps the page links as they are written"
    (is (= "- [[a [[b]] c]] #[[d]] [e]([[f]])\n" (markdown-of "[[a [[b]] c]] #[[d]] [e]([[f]])"))))
  (testing "is empty for no uids"
    (is (= "" (copy-text/markdown []))))
  (testing "throws for a uid that is not that of a block"
    (doseq [[what uid] not-blocks]
      (is (thrown? :default (copy-text/markdown [uid])) what)
      (is (thrown? :default (copy-text/markdown ["core" uid])) (str what " after a block")))))


(deftest references
  (testing "show the text of the block, inside the double parentheses"
    (is (= "- see ((a mulberry))\n" (markdown-of "see ((mulberry))"))))
  (testing "find a block by a uid as the app makes them"
    (d/transact! db/dsdb [{:block/uid "0a9f3c1e7" :block/string "a medlar"} {:block/uid "Zk_4-T9xq" :block/string "a sloe"}])
    (is (= "- ((a medlar)) ((a sloe))\n" (markdown-of "((0a9f3c1e7)) ((Zk_4-T9xq))"))))
  (testing "show the text each time"
    (is (= "- ((a mulberry)) ((a mulberry))\n" (markdown-of "((mulberry)) ((mulberry))"))))
  (testing "show the text of a block that is inside"
    (let [parent (write! "parent")]
      (d/transact! db/dsdb [{:block/uid parent
                             :block/children [{:block/uid "child" :block/order 0 :block/string "((mulberry))"}]}])
      (is (= "- parent\n    - ((a mulberry))\n" (copy-text/markdown [parent])))))
  (testing "take the text as it is, with no character taken for a pattern"
    (is (= "- it ((costs $$ $& $1))\n" (copy-text/markdown ["citing-price"]))))
  (testing "to no block or page stay as they are"
    (is (= "- ((nothing)) ((a mulberry)) ((two words))\n"
           (markdown-of "((nothing)) ((mulberry)) ((two words))"))))
  (testing "to a page become empty double parentheses"
    (is (= "- on (())\n" (markdown-of "on ((page-red))")))))


(deftest plain-text-of-blocks
  (testing "has no dashes"
    (is (= "Core\n" (copy-text/plain ["core"]))))
  (testing "takes the blocks in the order of the uids"
    (is (= "Core\nWax\n" (copy-text/plain ["core" "wax"])))
    (is (= "Wax\nCore\n" (copy-text/plain ["wax" "core"]))))
  (testing "has all that is inside them, in the order of the outline, four spaces for each level, without properties"
    (is (= (str "Apple Fruit\n"
                "    Skin of Fruit\n"
                "        Wax\n"
                "    Core\n"
                "Core\n")
           (copy-text/plain ["apple" "core"]))))
  (testing "keeps a line break inside a text, with no spaces after it"
    (is (= "Plum\nand its stone\n" (copy-text/plain ["plum"]))))
  (testing "takes the brackets off page links"
    (is (= "a b #c d\n" (plain-of "[[a]] [[b]] #[[c]] [[d]]")))
    (is (= "two words, 3 more/less\n" (plain-of "[[two words]], [[3 more/less]]"))))
  (testing "takes only the inner brackets off a page link with one inside"
    (is (= "[[a b c]]\n" (plain-of "[[a [[b]] c]]"))))
  (testing "writes a named link to a page as its name"
    (is (= "see name.\n" (plain-of "see [name]([[page]]).")))
    (is (= "a name and another\n" (plain-of "[a name]([[one page]]) and [another]([[page 2]])"))))
  (testing "writes a named link to a block as its name"
    (is (= "name\n" (plain-of "[name](((mulberry)))"))))
  (testing "takes two parentheses for a reference, not for a link"
    (is (= "[name]((a mulberry))\n" (plain-of "[name]((mulberry))"))))
  (testing "leaves a named link to a web address"
    (is (= "[name](https://example.com)\n" (plain-of "[name](https://example.com)"))))
  (testing "leaves a named link to a page whose name has a page link in it"
    (is (= "[name]([[a b]])\n" (plain-of "[name]([[a [[b]]]])"))))
  (testing "shows the text of a reference, and keeps the brackets of that text"
    (is (= "see ((the [[Quince]])) and ((the [[Quince]]))\n"
           (copy-text/plain ["citing"]))))
  (testing "leaves a reference to no block"
    (is (= "((nothing))\n" (plain-of "((nothing))"))))
  (testing "is empty for no uids"
    (is (= "" (copy-text/plain []))))
  (testing "throws for a uid that is not that of a block"
    (doseq [[what uid] not-blocks]
      (is (thrown? :default (copy-text/plain [uid])) what)
      (is (thrown? :default (copy-text/plain ["core" uid])) (str what " after a block")))))


(deftest plain-text-of-one-block
  (testing "leaves out what is inside the block"
    (is (= "Apple Fruit\n" (copy-text/plain-block "apple"))))
  (testing "is written as plain text is"
    (is (= "name b ((a mulberry))\n" (copy-text/plain-block (write! "[name]([[a]]) [[b]] ((mulberry))")))))
  (testing "throws for a uid that is not that of a block"
    (doseq [[what uid] not-blocks]
      (is (thrown? :default (copy-text/plain-block uid)) what))))
