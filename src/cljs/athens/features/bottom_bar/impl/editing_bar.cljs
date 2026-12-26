(ns ^:no-doc athens.features.bottom-bar.impl.editing-bar
  "Feeds BottomBar/EditingBar: what it can do to the block being edited, and
  what its buttons do - the same things the keyboard does. The bottom bar
  decides whether it is on screen."
  (:require
    ["/components/BottomBar/EditingBar" :refer [EditingBar]]
    [athens.common-db                    :as common-db]
    [athens.db                           :as db]
    [athens.editing                      :as editing]
    [athens.editor-elements              :as editor-elements]
    [athens.events.inline-search         :as inline-search.events]
    [athens.lib.undo.core                :as undo]
    [athens.reactive                     :as reactive]
    [athens.views.blocks.textarea-keydown :as textarea-keydown]
    [re-frame.core                       :as rf]
    [reagent.core                        :as r]))


(rf/reg-sub
  ::history
  (fn [db [_ editing-uid text]]
    {:can-undo (editing/can-undo? db editing-uid text)
     :can-redo (pos? (undo/count-redo db))}))


(defn- moves
  "Which of indent and outdent would move the block in `textarea`."
  [textarea editing-uid context-root-uid]
  (let [[uid] (common-db/uid-and-embed-id editing-uid)
        eid   (common-db/e-by-av @db/dsdb :block/uid uid)]
    (if (or (nil? eid)
            (not (editor-elements/moves-with-tab? textarea)))
      {:can-indent false :can-outdent false}
      {:can-indent  (some? (editing/indent-target editing-uid))
       :can-outdent (some? (editing/unindent-parent {:uid              editing-uid
                                                     :element          textarea
                                                     :context-root-uid context-root-uid}))})))


(defn- target-textarea
  "The editor to act on, focused. The focused one when it is this block's: a
  block open in two places has two editors."
  [editing-uid]
  (let [id     (editor-elements/editor-id editing-uid)
        active (.-activeElement js/document)]
    (if (= id (some-> active .-id))
      active
      (when-let [textarea (editor-elements/editor editing-uid)]
        (.focus textarea)
        textarea))))


(defn- move!
  "Runs `act` on the editor, noting its caret: moving a block remounts its
  editor, which drops focus, and undo and redo do not bring it back."
  [refocus editing-uid act]
  (when-let [textarea (target-textarea editing-uid)]
    (reset! refocus {:textarea textarea
                     :uid      editing-uid
                     :start    (.-selectionStart textarea)
                     :end      (.-selectionEnd textarea)})
    (act textarea)))


(defn- restore-focus!
  [refocus editing-uid textarea]
  (let [{previous :textarea :keys [uid start end]} @refocus]
    (when (and textarea
               (= uid editing-uid)
               (not= previous textarea)
               (= (.-activeElement js/document) (.-body js/document)))
      (reset! refocus nil)
      (.focus textarea)
      (.setSelectionRange textarea start end))))


(defn editing-bar
  "The editing bar for the block `editing-uid`, whose editor is `textarea`."
  [_editing-uid _textarea]
  (let [refocus (atom nil)
        ;; What the editor holds: a view hears of it only from the editor.
        text    (r/atom nil)
        read!   (fn [textarea] (reset! text (some-> textarea editor-elements/draft)))
        typed!  (fn [e] (when (editor-elements/editor? (.-target e)) (read! (.-target e))))]
    (r/create-class
      {:display-name "editing-bar"
       :component-did-mount
       (fn [this]
         (.addEventListener js/document "input" typed!)
         (read! (nth (r/argv this) 2)))
       :component-will-unmount
       (fn [_]
         (.removeEventListener js/document "input" typed!))
       :component-did-update
       (fn [this]
         (let [[_ editing-uid textarea] (r/argv this)]
           (read! textarea)
           (restore-focus! refocus editing-uid textarea)))
       :reagent-render
       (fn [editing-uid textarea]
         (let [context-root-uid             @(rf/subscribe [:current-route/uid])
               {:keys [can-indent
                       can-outdent]}        (reactive/compute moves textarea editing-uid context-root-uid)
               {:keys [can-undo can-redo]}  @(rf/subscribe [::history editing-uid @text])
               type!                        (fn [char key-code times]
                                              (when-let [target (target-textarea editing-uid)]
                                                (dotimes [_ times]
                                                  (textarea-keydown/type-char! target char key-code))))]
           [:> EditingBar
            {:canIndent      can-indent
             :canOutdent     can-outdent
             :canUndo        can-undo
             :canRedo        can-redo
             :onIndent       #(move! refocus editing-uid (fn [t] (textarea-keydown/press-key! t "Tab" 9 false)))
             :onOutdent      #(move! refocus editing-uid (fn [t] (textarea-keydown/press-key! t "Tab" 9 true)))
             :onUndo         #(move! refocus editing-uid (fn [_] (editing/undo!)))
             :onRedo         #(move! refocus editing-uid (fn [_] (rf/dispatch [:redo])))
             :onPageLink     #(type! "[" 219 2)
             :onCommand      #(type! "/" 191 1)
             ;; Escape closes an open menu first; here the keyboard goes too.
             :onHideKeyboard (fn []
                               (rf/dispatch-sync [::inline-search.events/close! editing-uid])
                               (some-> (target-textarea editing-uid)
                                       (textarea-keydown/press-key! "Escape" 27 false)))}]))})))
