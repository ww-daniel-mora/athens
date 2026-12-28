(ns athens.features.editor.core-test
  (:require
    ["/components/App/ContextMenuContext" :refer [ContextMenuProvider]]
    ["/theme/theme"                       :refer [theme]]
    ["@chakra-ui/react"                   :refer [ChakraProvider]]
    ["react-dom"                          :refer [flushSync]]
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.graph.atomic    :as atomic-ops]
    [athens.common-events.graph.ops       :as graph-ops]
    [athens.common-events.resolver.atomic :as resolver]
    [athens.db                            :as db]
    [athens.events]
    [athens.features.editor.core          :as editor]
    [athens.features.graph.core           :as graph]
    [athens.lib.undo.core                 :as undo]
    [cljs.test                            :refer-macros [deftest is testing use-fixtures]]
    [clojure.string                       :as str]
    [datascript.core                      :as d]
    [day8.re-frame.test                   :refer-macros [run-test-sync]]
    [re-frame.core                        :as rf]
    [re-frame.db                          :as rf-db]
    [reagent.core                         :as r]
    [reagent.dom.client                   :as rdom]))


(def ^:private saved (atom nil))


(defn- edit-graph!
  [op]
  (resolver/resolve-transact! db/dsdb (common-events/build-atomic-event op)))


(defn- block!
  [uid position string]
  (edit-graph! (atomic-ops/make-block-new-op uid position))
  (edit-graph! (graph-ops/build-block-save-op @db/dsdb uid string)))


;; Notes
;;   alpha9001
;;     child9002
;;   delta9003
(use-fixtures :each
  {:before (fn []
             (reset! saved {:dsdb @db/dsdb :app-db @rf-db/app-db})
             (d/reset-conn! db/dsdb @(common-db/create-conn))
             (graph/follow!)
             (edit-graph! (atomic-ops/make-page-new-op "Notes"))
             (block! "alpha9001" {:page/title "Notes" :relation :last} "alpha")
             (block! "child9002" {:block/uid "alpha9001" :relation :last} "child")
             (block! "delta9003" {:page/title "Notes" :relation :last} "delta"))
   :after  (fn []
             (graph/pause!)
             (d/reset-conn! db/dsdb (:dsdb @saved))
             (reset! rf-db/app-db (:app-db @saved)))})


(defn- string-of
  [uid]
  (common-db/get-block-string @db/dsdb uid))


(defn- outline
  ([]
   (outline [:node/title "Notes"]))
  ([eid]
   (mapv (fn [uid]
           (into [(string-of uid)] (outline [:block/uid uid])))
         (common-db/get-children-uids @db/dsdb eid))))


(defn- synced
  [f]
  (run-test-sync
    (reset! rf-db/app-db {})
    (f)))


(defn- on-screen
  "Calls `f` with an element that `view` is drawn in."
  [view f]
  (let [container (js/document.createElement "div")
        root      (do (js/document.body.appendChild container)
                      (rdom/create-root container))]
    ;; The menus close when they cannot tell where the caret is, as in a corner.
    (set! (.. container -style -cssText) "position: fixed; left: 100px; top: 100px;")
    (try
      (flushSync #(rdom/render root [:> ChakraProvider {:value theme} [:> ContextMenuProvider view]]))
      (f container)
      (finally
        (rdom/unmount root)
        (.remove container)))))


(defn- area
  [container]
  (.querySelector container "textarea"))


(defn- focus!
  [textarea start]
  (.focus textarea)
  (.setSelectionRange textarea start start))


(defn- press!
  "Sends `textarea` a key as a keyboard does."
  [textarea key key-code & {:as more}]
  (.dispatchEvent textarea (js/KeyboardEvent. "keydown" (clj->js (merge {:key key :keyCode key-code :bubbles true :cancelable true} more)))))


(defn- hooks
  "Hooks for a field that holds `text`, which records each call in `calls`."
  [text calls]
  {:read-value text
   :show-edit? (r/atom true)
   :update-fn  #(reset! text %)
   :save-fn    #(swap! calls conj :save)})


(deftest field
  (testing "draws the text of the caller, and says what is typed and when to save"
    (synced
      (fn []
        (let [text  (atom "alpha")
              calls (atom [])]
          (on-screen
            [editor/field {:block/uid "alpha9001"} (assoc (hooks text calls)
                                                          :placeholder "Say it"
                                                          :aria-label "A note"
                                                          :enter-key-hint "send"
                                                          :cancellable? true)]
            (fn [container]
              (let [t (area container)]
                (is (= ["alpha" "Say it" "A note" "send"]
                       [(.-value t) (.-placeholder t) (.getAttribute t "aria-label") (.getAttribute t "enterkeyhint")]))
                (focus! t 5)
                (editor/type-char! t "x" 88)
                (is (= "alphax" @text))
                (.blur t)
                (is (= [:save] @calls))))))))
    (testing "lets the caller say what each special key does"
      (synced
        (fn []
          (let [text  (atom "alpha")
                calls (atom [])
                note  #(swap! calls conj %)]
            (on-screen
              [editor/field {:block/uid "alpha9001"}
               (assoc (hooks text calls)
                      :enter-handler     (fn [uid k] (note [:enter uid (:start k)]))
                      :cmd-enter-handler (fn [uid k] (note [:cmd-enter uid (:start k)]))
                      :tab-handler       (fn [k] (note [:tab (:shift k)]))
                      :esc-handler       (fn [_ uid] (note [:escape uid]))
                      :backspace-handler (fn [uid value] (note [:backspace uid value]))
                      :delete-handler    (fn [uid k] (note [:delete uid (:end k)])))]
              (fn [container]
                (let [t (area container)]
                  (focus! t 2)
                  (press! t "Enter" 13)
                  (press! t "Enter" 13 :ctrlKey true :metaKey true)
                  (press! t "Tab" 9)
                  (press! t "Tab" 9 :shiftKey true)
                  (press! t "Escape" 27)
                  (focus! t 0)
                  (press! t "Backspace" 8)
                  (press! t "Delete" 46)
                  (is (= [[:enter "alpha9001" 2] [:cmd-enter "alpha9001" 2] [:tab false] [:tab true]
                          [:escape "alpha9001"] [:backspace "alpha9001" "alpha"] [:delete "alpha9001" 0]]
                         @calls))
                  (is (= [["alpha" ["child"]] ["delta"]] (outline))))))))))))


(defn- paste!
  "Pastes `text` into `textarea` as a browser does."
  [textarea text]
  (let [data (js/DataTransfer.)]
    (.setData data "text/plain" text)
    (.dispatchEvent textarea (js/ClipboardEvent. "paste" #js {:clipboardData data :bubbles true :cancelable true}))))


(deftest field-options
  (testing ":default-verbatim-paste? keeps pasted lines in the one text"
    (synced
      (fn []
        (let [text (atom "")]
          (on-screen
            [editor/field {:block/uid "delta9003"} (assoc (hooks text (atom [])) :default-verbatim-paste? true)]
            (fn [container]
              (focus! (area container) 0)
              (paste! (area container) "a\nb")
              (is (= "a\nb" (.-value (area container))))
              (is (= [["alpha" ["child"]] ["delta"]] (outline))))))))))


(deftest mouse-up-after-a-press-in-a-field
  (synced
    (fn []
      (on-screen
        [editor/field {:block/uid "delta9003"} (hooks (atom "") (atom []))]
        (fn [container]
          (let [sent (atom [])
                up!  #(js/document.dispatchEvent (js/MouseEvent. "mouseup" #js {:bubbles true}))]
            (swap! rf-db/app-db assoc :mouse-down false)
            (.dispatchEvent (area container) (js/MouseEvent. "mousedown" #js {:bubbles true}))
            (with-redefs [rf/dispatch #(swap! sent conj %)]
              (up!)
              (up!))
            (testing "is heard once"
              (is (= [[:mouse-down/unset]] @sent)))))))))


(deftest edit
  (testing "puts the cursor in the editor, at the place given, before it returns"
    (synced
      (fn []
        (on-screen
          [editor/field {:block/uid "delta9003"} (assoc (hooks (atom "delta") (atom [])) :show-edit? (r/atom false))]
          (fn [container]
            (is (nil? (area container)))
            (editor/edit! "delta9003" 2)
            (is (identical? (area container) (.-activeElement js/document)))
            (is (= 2 (.-selectionStart (area container))))
            (is (= "delta9003" @(rf/subscribe [:editing/uid])))
            (is (true? @(rf/subscribe [:editing/is-editing "delta9003"])))
            (is (false? @(rf/subscribe [:editing/is-editing "alpha9001"])))))))))


(defn- edited
  "The outline and the text of the block with the cursor after `f`."
  [f]
  (let [seen (atom nil)]
    (synced (fn []
              (f)
              (reset! seen [(outline) (some-> (:editing/uid @rf-db/app-db) string-of)])))
    @seen))


(deftest what-enter-does
  (testing "enter! splits at the caret, and the next key lands in the new block"
    (is (= [[["alpha" ["child"]] ["de"] ["lta"]] "lta"]
           (edited #(editor/enter! "delta9003" {:value "delta" :start 2})))))
  (testing "split! puts the rest where it is told"
    (is (= [[["alpha" ["child"]] ["d" ["e"]] ["lta"]] "e"]
           (edited #(editor/split! {:uid "delta9003" :value "de" :index 1 :relation :first})))))
  (testing "add-child! gives an empty first child, to a block or a page"
    (is (= [[["alpha" [""] ["child"]] ["d" ["e"]] ["lta"]] ""]
           (edited #(editor/add-child! "alpha9001"))))
    (is (= [""] (first (first (edited #(editor/add-child! (common-db/get-page-uid @db/dsdb "Notes")))))))))


(deftest save-typed
  (testing "saves what the focused editor holds, and says so"
    (synced
      (fn []
        (on-screen
          [editor/field {:block/uid "delta9003"} (hooks (atom "delta") (atom []))]
          (fn [container]
            (let [t (area container)]
              (focus! t 5)
              (is (nil? (editor/save-typed!)))
              (editor/type-char! t "!" 49)
              (is (= :saved (editor/save-typed!)))
              (is (= "delta!" (string-of "delta9003")))
              (rf/reg-event-fx :resolve-transact-forward (fn [_ _] nil))
              (editor/type-char! t "?" 191)
              (is (= :refused (editor/save-typed!)))))))))
  (testing "is nil without an editor"
    (is (nil? (editor/save-typed!)))))


(deftest moving
  (testing ":indent and :unindent move the block and keep the cursor"
    (synced
      (fn []
        (on-screen
          [editor/field {:block/uid "delta9003"} (hooks (atom "delta") (atom []))]
          (fn [container]
            (focus! (area container) 5)
            (editor/move! :indent (area container))
            (is (= [["alpha" ["child"] ["delta"]]] (outline)))
            (is (= "delta9003" (:editing/uid @rf-db/app-db)))
            (editor/move! :unindent (area container))
            (is (= [["alpha" ["child"]] ["delta"]] (outline)))
            (is (= "delta9003" (:editing/uid @rf-db/app-db))))))))
  (testing "an editor with its own Tab does that instead"
    (synced
      (fn []
        (let [tabs (atom [])]
          (on-screen
            [editor/field {:block/uid "delta9003"} (assoc (hooks (atom "delta") (atom [])) :tab-handler #(swap! tabs conj (:shift %)))]
            (fn [container]
              (focus! (area container) 5)
              (editor/move! :indent (area container))
              (editor/move! :unindent (area container))
              (is (= [false true] @tabs))
              (is (= [["alpha" ["child"]] ["delta"]] (outline)))))))))
  (testing ":undo saves what is typed first, and undoes that; :redo brings it back"
    (synced
      (fn []
        (on-screen
          [editor/field {:block/uid "delta9003"} (hooks (atom "delta") (atom []))]
          (fn [container]
            (focus! (area container) 5)
            (editor/type-char! (area container) "!" 49)
            (editor/move! :undo)
            (is (= "delta" (string-of "delta9003")))
            (editor/move! :redo)
            (is (= "delta!" (string-of "delta9003")))))))))


(deftest what-can-move
  (testing "can-undo? with an edit to undo or text that is not saved"
    (is (= [false true true]
           [(editor/can-undo? {} "delta9003" "delta")
            (editor/can-undo? {} "delta9003" "delta!")
            (editor/can-undo? (undo/record-edit {} "id" :edit) "delta9003" "delta")])))
  (testing "can-leave? not out of a page, the zoomed block or nothing"
    (is (= [true false false false]
           [(editor/can-leave? {:block/uid "alpha9001"} nil "delta9003")
            (editor/can-leave? {:block/uid "alpha9001" :node/title "Notes"} nil nil)
            (editor/can-leave? {:block/uid "alpha9001"} nil "alpha9001")
            (editor/can-leave? nil nil nil)])))
  (testing "indent-target is under the block above, or nil for a first block"
    (is (= {:block/uid "alpha9001" :relation :last} (editor/indent-target "delta9003")))
    (is (nil? (editor/indent-target "alpha9001"))))
  (testing "unindent-parent is the parent, or nil on the first level or the zoomed block"
    (is (= "alpha9001" (:block/uid (editor/unindent-parent {:uid "child9002"}))))
    (is (nil? (editor/unindent-parent {:uid "delta9003"})))
    (is (nil? (editor/unindent-parent {:uid "child9002" :context-root-uid "alpha9001"})))))


(deftest deleting-a-block
  (testing "is possible only with no block under it"
    (synced
      (fn []
        (is (= [false true] [(editor/can-delete? "alpha9001") (editor/can-delete? "delta9003")]))
        (is (nil? (editor/delete-block! :test/delete "alpha9001")))
        (is (true? (editor/delete-block! :test/delete "delta9003")))
        (is (= [["alpha" ["child"]]] (outline))))))
  (testing "with Backspace puts the cursor in the block above"
    (is (= [[["alpha"]] "alpha"]
           (edited #(editor/delete-block-via-backspace! :test/delete "child9002"))))))


(deftest put-by-athens
  (testing "is true until a key is pressed in the block that its page opened in"
    (synced
      (fn []
        (rf/dispatch [:editing/page-opened (common-db/get-page-uid @db/dsdb "Notes")])
        (is (= [true false] [(editor/put-by-athens? "alpha9001") (editor/put-by-athens? "delta9003")]))
        (js/document.dispatchEvent (js/KeyboardEvent. "keydown" #js {:key "a"}))
        (is (false? (editor/put-by-athens? "alpha9001")))))))


(defn- menu-type
  []
  (get-in @rf-db/app-db [:inline-search "delta9003" :type]))


(deftest typing-from-a-button
  (testing "type-char! types as a keyboard does: brackets get their pair and open a menu"
    (synced
      (fn []
        (let [text (atom "")]
          (on-screen
            [editor/field {:block/uid "delta9003"} (hooks text (atom []))]
            (fn [container]
              (let [t (area container)]
                (focus! t 0)
                (editor/type-char! t "[" 219)
                (editor/type-char! t "[" 219)
                (is (= "[[]]" @text))
                (is (= :page (menu-type)))))))))))


(deftest leaving
  (testing "closes the open menu, and leaves the editor as Escape does"
    (synced
      (fn []
        (let [escaped (atom [])]
          (on-screen
            [editor/field {:block/uid "delta9003"} (assoc (hooks (atom "") (atom [])) :esc-handler (fn [_ uid] (swap! escaped conj [uid (menu-type)])))]
            (fn [container]
              (focus! (area container) 0)
              (editor/type-char! (area container) "/" 191)
              (is (= :slash (menu-type)))
              (.blur (area container))
              (editor/leave! "delta9003")
              (is (nil? (menu-type)))
              (is (= [["delta9003" nil]] @escaped))))))))
  (testing "takes only the focus from an editor whose Escape drops the change"
    (synced
      (fn []
        (let [escaped (atom 0)]
          (on-screen
            [editor/field {:block/uid "delta9003"} (assoc (hooks (atom "") (atom []))
                                                          :cancellable? true
                                                          :esc-handler (fn [_ _] (swap! escaped inc)))]
            (fn [container]
              (focus! (area container) 0)
              (editor/leave! "delta9003")
              (is (not (identical? (area container) (.-activeElement js/document))))
              (is (zero? @escaped))))))))
  (testing "closes the menu of an editor that is not on screen"
    (synced
      (fn []
        (swap! rf-db/app-db assoc-in [:inline-search "child9002" :type] :slash)
        (editor/leave! "child9002")
        (is (nil? (get-in @rf-db/app-db [:inline-search "child9002" :type])))))))


(defn- offered
  "The entries of the \"/\" menu on screen."
  []
  (vec (array-seq (.querySelectorAll js/document "[id^=\"dropdown-item-\"]"))))


(deftest add-command
  (let [got (atom [])]
    (editor/add-command! {:id      ::stamp
                          :after   "Todo"
                          :entries (fn [app] (when (::on app) [{:caption "Stamp" :icon "span" :section "Mine"}]))
                          :run!    (fn [context caption] (swap! got conj [context caption]))})
    (editor/add-command! {:id      ::tail
                          :entries (fn [app] (when (::on app) [{:caption "Tail" :icon "span"}]))
                          :run!    (fn [_ _])})
    (testing "puts the entries after the built-in one, or at the end, and runs the one picked"
      (synced
        (fn []
          (swap! rf-db/app-db assoc ::on true)
          (let [text (atom "milk ")]
            (on-screen
              [editor/field {:block/uid "delta9003"} (hooks text (atom []))]
              (fn [container]
                (focus! (area container) 5)
                (editor/type-char! (area container) "/" 191)
                (r/flush)
                (let [captions (mapv #(.-textContent %) (offered))]
                  (is (= ["Stamp" "Current Time"] (mapv #(str/replace (get captions % "") "cmd-enter" "") [1 2])))
                  (is (= "Tail" (peek captions))))
                (some-> (second (offered)) .click)
                (is (= [[{:uid "delta9003" :text "milk "} "Stamp"]] @got))))))))
    (testing "offers only what applies now"
      (synced
        (fn []
          (on-screen
            [editor/field {:block/uid "delta9003"} (hooks (atom "") (atom []))]
            (fn [container]
              (focus! (area container) 0)
              (editor/type-char! (area container) "/" 191)
              (r/flush)
              (is (seq (offered)))
              (is (not-any? #{"Stamp" "Tail"} (map #(.-textContent %) (offered)))))))))))
