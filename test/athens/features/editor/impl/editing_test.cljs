(ns athens.features.editor.impl.editing-test
  "What the moves of the editor promise. Each one changes the graph and names the
  editor that takes the next key before it returns."
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.graph.atomic    :as atomic-ops]
    [athens.common-events.graph.ops       :as graph-ops]
    [athens.common-events.resolver.atomic :as atomic-resolver]
    [athens.db                            :as db]
    [athens.events]
    [athens.features.editor.impl.editing  :as editing]
    [athens.features.graph.core           :as graph]
    [athens.features.records.core         :as records]
    [athens.lib.embeds.core               :as embeds]
    [athens.lib.undo.core                 :as undo]
    [cljs.test                            :refer-macros [deftest is testing use-fixtures]]
    [datascript.core                      :as d]
    [day8.re-frame.test                   :refer-macros [run-test-sync]]
    [re-frame.core                        :as rf]
    [re-frame.db                          :as rf-db]))


(def ^:private saved (atom nil))


(defn- edit-graph!
  [op]
  (atomic-resolver/resolve-transact! db/dsdb (common-events/build-atomic-event op)))


;; Notes
;;   one
;;     child
;;   two
(use-fixtures :each
  {:before (fn []
             (reset! saved {:dsdb @db/dsdb :app-db @rf-db/app-db})
             (d/reset-conn! db/dsdb @(common-db/create-conn))
             (graph/follow!)
             (edit-graph! (atomic-ops/make-page-new-op "Notes"))
             (doseq [[uid position] [["one" {:page/title "Notes" :relation :last}]
                                     ["child" {:block/uid "one" :relation :last}]
                                     ["two" {:page/title "Notes" :relation :last}]]]
               (edit-graph! (atomic-ops/make-block-new-op uid position))
               (edit-graph! (graph-ops/build-block-save-op @db/dsdb uid uid))))
   :after  (fn []
             (graph/pause!)
             (d/reset-conn! db/dsdb (:dsdb @saved))
             (reset! rf-db/app-db (:app-db @saved)))})


(defn- outline
  ([]
   (outline [:node/title "Notes"]))
  ([eid]
   (let [db @db/dsdb]
     (mapv (fn [uid]
             (into [(common-db/get-block-string db uid)] (outline [:block/uid uid])))
           (common-db/get-children-uids db eid)))))


(defn- after
  "The outline and the edited block's text after `move!`."
  [move!]
  (let [seen (atom nil)]
    (run-test-sync
      (reset! rf-db/app-db {})
      (move!)
      (reset! seen {:outline (outline)
                    :editing (some->> (:editing/uid @rf-db/app-db)
                                      (common-db/get-block-string @db/dsdb))}))
    @seen))


(deftest enter
  (testing "at the end of a block edits a new one after it"
    (is (= {:outline [["one" ["child"]] ["two"] [""]] :editing ""}
           (after #(editing/enter! "two" {:value "two" :start 3})))))
  (testing "in the middle of the text splits it"
    (is (= {:outline [["one" ["child"]] ["t"] ["wo"] [""]] :editing "wo"}
           (after #(editing/enter! "two" {:value "two" :start 1}))))))


(deftest split-block
  (testing "puts the rest of the text where it is told, and edits that"
    (is (= {:outline [["one" ["child"]] ["t" ["wo"]]] :editing "wo"}
           (after #(editing/split-block! {:uid "two" :value "two" :index 1 :relation :first}))))))


(deftest add-child
  (testing "edits a new first child"
    (is (= {:outline [["one" [""] ["child"]] ["two"]] :editing ""}
           (after #(editing/add-child! "one"))))))


(deftest undo
  (testing "is possible for text that is typed and not saved, before any other edit"
    (is (= [false true true]
           [(editing/can-undo? {} "two" "two")
            (editing/can-undo? {} "two" "two!")
            (editing/can-undo? (undo/record-edit {} "id" :edit) "two" "two")]))))


(deftest the-uid-in-an-embed
  (testing "a block goes by the uid of its editor"
    (is (= [["one" ["child"]] ["t" ["wo"]]]
           (:outline (after #(editing/split-block! {:uid (embeds/inside "two" "1") :value "two" :index 1 :relation :first})))))
    (is (= [["one" [""] ["child"]] ["t" ["wo"]]]
           (:outline (after #(editing/add-child! (embeds/inside "one" "1"))))))))


(deftest backspace
  (testing "joins the text to the block above, and edits that"
    (is (= {:outline [["one" ["childtwo"]]] :editing "childtwo"}
           (after #(editing/backspace! "two" "two" nil)))))
  (testing "keeps a block when both it and the one above have children"
    (edit-graph! (atomic-ops/make-block-new-op "three" {:page/title "Notes" :relation :last}))
    (edit-graph! (atomic-ops/make-block-new-op "four" {:block/uid "three" :relation :last}))
    (is (= [["one" ["childtwo"]] ["" [""]]]
           (:outline (after #(editing/backspace! "three" "" nil)))))))


(deftest a-refused-save
  (testing "stops the edit: the block and the editor stay where they are"
    (let [tried (atom 0)
          moved (atom [])
          told  (atom [])]
      (run-test-sync
        (reset! rf-db/app-db {})
        (rf/reg-event-fx :resolve-transact-forward (fn [_ _] (swap! tried inc) nil))
        (rf/reg-event-fx :editing/uid (fn [_ [_ & where]] (swap! moved conj where) nil))
        (rf/reg-event-fx :check-for-mentions (fn [_ [_ & what]] (swap! told conj what) nil))
        (editing/indent! {:uid "two" :string "[[@Bob]]"})
        (is (= 1 @tried))
        (is (empty? @told))
        (reset! tried 0)
        (editing/backspace! "two" "unsaved" nil)
        (is (= 1 @tried))
        (is (= [["one" ["child"]] ["two"]] (outline)))
        (is (empty? @moved))))))


(deftest an-unsaved-mention
  (testing "counts for the block that holds the text after the move"
    (let [checked (atom [])]
      (run-test-sync
        (reset! rf-db/app-db {})
        (rf/reg-event-fx :check-for-mentions (fn [_ [_ & what]] (swap! checked conj what) nil))
        (editing/backspace! "two" "[[@Bob]]" nil)
        (is (= [["child" "[[@Bob]]"]] @checked))))))


(deftest indent
  (testing "moves the block under the one above, with the text that was typed"
    (is (= {"two" {:block/uid "one" :relation :last} "one" nil}
           {"two" (editing/indent-target "two") "one" (editing/indent-target "one")}))
    (is (= (editing/indent-target "two") (editing/indent-target (embeds/inside "two" "1"))))
    (is (= {:outline [["one" ["child"] ["two!"]]] :editing "two!"}
           (after #(editing/indent! {:uid "two" :string "two!"})))))
  (testing "does nothing to a first block"
    (is (= [["one" ["child"] ["two!"]]]
           (:outline (after #(editing/indent! {:uid "one" :string "one"})))))))


(deftest unindent
  (testing "is possible below the first level of what is shown"
    (is (nil? (editing/unindent-parent {:uid "two"})))
    (is (= "one" (:block/uid (editing/unindent-parent {:uid "child"}))))
    (is (nil? (editing/unindent-parent {:uid "child" :context-root-uid "one"}))))
  (testing "moves the block out after its parent, with the text that was typed"
    (is (= {:outline [["one"] ["child!"] ["two"]] :editing "child!"}
           (after #(editing/unindent! {:uid "child" :string "child!"})))))
  (testing "does nothing at the level of the page"
    (is (= [["one"] ["child!"] ["two"]]
           (:outline (after #(editing/unindent! {:uid "two" :string "two"})))))))


(deftest in-an-embed
  (let [embed (.createElement js/document "div")]
    (set! (.-className embed) "block-embed")
    (set! (.-innerHTML embed) "<div data-uid='one'><textarea></textarea></div>")
    (let [textarea (.querySelector embed "textarea")
          enter    (fn [uid value start]
                     (:outline (after #(editing/enter! uid {:value value :start start :target textarea}))))]
      (testing "a child of the block that it shows does not leave it"
        (is (nil? (editing/unindent-parent {:uid "child" :element textarea})))
        (is (= [["one" ["child"]] ["two"]]
               (:outline (after #(editing/unindent! {:uid     "child"
                                                     :element textarea
                                                     :string  "child"}))))))
      (testing "Backspace removes neither the block that it shows nor one outside it"
        (let [before (outline)]
          (is (= before (:outline (after #(editing/backspace! (embeds/inside "one" "e") "one" textarea)))))
          (is (= before (:outline (after #(editing/backspace! (embeds/inside "two" "e") "two" textarea ["child" "child"])))))))
      (testing "Enter in an empty child makes another one"
        (is (= [["one" [""] [""]] ["two"]] (enter "child" "" 0))))
      (testing "Enter in the block that it shows makes a child of it"
        (is (= [["on" ["e" [""] [""]]] ["two"]] (enter (embeds/inside "one" "e") "one" 2)))))))


(defn- with-a-part
  "Calls `f` in a browser that has the pages and these blocks. `f` gets a function that
  returns the questions for the server, and one that brings the rest of the graph."
  [uids f]
  (let [server @db/dsdb
        said   (fn [put] {:put put :remove []})
        start  (into (records/pages server) (map #(records/of server %)) uids)
        asked  (atom [])]
    (d/reset-conn! db/dsdb (records/graph start))
    (graph/told! @db/dsdb (said start) (said start))
    (graph/on-missing! #(swap! asked conj %))
    (f #(deref asked)
       (fn []
         (let [change (said (records/all server))]
           (d/transact! db/dsdb (records/tx @db/dsdb change))
           (graph/told! @db/dsdb change change))))
    (graph/on-missing! (constantly false))
    (graph/forget!)))


(deftest with-a-block-and-not-those-beside-it
  (let [notes {:near (common-db/get-page-uid @db/dsdb "Notes")}]
    (doseq [[edit! done] {#(editing/indent! {:uid "two" :string "two"})
                          [["one" ["child"] ["two"]]]
                          #(editing/backspace! "two" "two" nil)
                          [["one" ["childtwo"]]]}]
      (let [server @db/dsdb]
        (with-a-part ["two"]
          (fn [asked bring-the-rest!]
            (testing "an edit asks for them, and changes nothing yet"
              (is (= [["two"]] (:outline (after edit!))))
              (is (= notes (first (asked)))))
            (testing "and is made when they are here"
              (bring-the-rest!)
              (is (= done (:outline (after edit!)))))))
        (d/reset-conn! db/dsdb server)))))


(deftest with-a-block-and-not-what-is-in-it
  (let [textarea (js/document.createElement "textarea")
        server   @db/dsdb]
    (with-a-part ["one" "two"]
      (fn [asked bring-the-rest!]
        (let [enter! #(editing/enter! "one" {:value "one" :start 2 :target textarea})]
          (testing "Enter in its text asks for that, and changes nothing yet"
            (is (= [["one"] ["two"]] (:outline (after enter!))))
            (is (= [{:near "one"}] (asked))))
          (testing "and takes it along when it is here"
            (bring-the-rest!)
            (is (= [["on"] ["e" ["child"]] ["two"]] (:outline (after enter!))))))))
    (d/reset-conn! db/dsdb server)))


(defn- remove*
  [all type g]
  (remove (fn [[t h]] (and (= t type) (identical? h g))) all))


(defn- listeners-left
  "Calls `f`, then `use!`, and returns the types of the document listeners that `f`
  added and that are still there."
  [f use!]
  (let [add    (.-addEventListener js/document)
        remove (.-removeEventListener js/document)
        left   (atom [])]
    (set! (.-addEventListener js/document)
          (fn [type g capture]
            (swap! left conj [type g])
            (.call add js/document type g capture)))
    (set! (.-removeEventListener js/document)
          (fn [type g capture]
            (swap! left (fn [all] (vec (remove* all type g))))
            (.call remove js/document type g capture)))
    (try
      (f)
      (use!)
      (finally
        (set! (.-addEventListener js/document) add)
        (set! (.-removeEventListener js/document) remove)))
    (map first @left)))


(defn- press-a-key!
  []
  (js/document.dispatchEvent (js/KeyboardEvent. "keydown" #js {:key "a"})))


(deftest the-listeners-for-the-caret
  (testing "of a page that opened are taken away when the caret is used"
    (run-test-sync
      (is (empty? (listeners-left #(rf/dispatch [:editing/page-opened (common-db/get-page-uid @db/dsdb "Notes")])
                                  press-a-key!))))))


(deftest the-listeners-for-a-page-that-loads
  (testing "are taken away when someone does something"
    (with-a-part []
      (fn [_ _]
        (let [page (common-db/get-page-uid @db/dsdb "Notes")]
          (run-test-sync
            (is (empty? (listeners-left #(rf/dispatch [:editing/page-opened page])
                                        press-a-key!)))))))))
