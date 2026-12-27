(ns ^:no-doc athens.features.bottom-bar.impl.editing-bar
  "Feeds BottomBar/EditingBar: what it can do to the block being edited, and
  what its buttons do - the same things the keyboard does. The bottom bar
  decides whether it is on screen."
  (:require
    ["/components/BottomBar/EditingBar" :refer [EditingBar]]
    [athens.common-db                    :as common-db]
    [athens.editing                      :as editing]
    [athens.editor-elements              :as editor-elements]
    [athens.events.inline-search         :as inline-search.events]
    [athens.features.dictation.core      :as dictation]
    [athens.features.graph.core          :as graph]
    [athens.lib.undo.core                :as undo]
    [athens.views.blocks.textarea-keydown :as textarea-keydown]
    [re-frame.core                       :as rf]
    [reagent.core                        :as r]))


(rf/reg-sub
  ::history
  (fn [db [_ editing-uid text]]
    {:can-undo (editing/can-undo? db editing-uid text)
     :can-redo (pos? (undo/count-redo db))}))


(rf/reg-sub
  ::dictation
  (fn [db _]
    {:dictates?   (dictation/enabled? db)
     :can-dictate (nil? (dictation/stage db))}))


(defn- moves
  "Which of indent and outdent would move the block in `textarea`."
  [textarea editing-uid context-root-uid properties?]
  (let [uid (common-db/own-uid editing-uid)]
    (if (editor-elements/moves-with-tab? textarea)
      {:can-indent  (pos? (.indexOf (graph/siblings uid properties?) uid))
       :can-outdent (editing/can-leave? (peek (graph/path uid)) textarea context-root-uid)}
      {:can-indent false :can-outdent false})))


(defn- target-textarea
  "The editor to act on, focused."
  [editing-uid]
  (when-let [textarea (editor-elements/editor editing-uid)]
    (.focus textarea)
    textarea))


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
               properties?                  (boolean (:properties @(rf/subscribe [:feature-flags])))
               {:keys [can-indent
                       can-outdent]}        (moves textarea editing-uid context-root-uid properties?)
               {:keys [can-undo can-redo]}  @(rf/subscribe [::history editing-uid @text])
               {:keys [dictates?
                       can-dictate]}        @(rf/subscribe [::dictation])
               type!                        (fn [char key-code times]
                                              (when-let [target (target-textarea editing-uid)]
                                                (dotimes [_ times]
                                                  (textarea-keydown/type-char! target char key-code))))]
           [:> EditingBar
            {:canIndent      can-indent
             :canOutdent     can-outdent
             :canUndo        can-undo
             :canRedo        can-redo
             :canDictate     can-dictate
             :onIndent       #(move! refocus editing-uid (fn [t] (textarea-keydown/press-key! t "Tab" 9 false)))
             :onOutdent      #(move! refocus editing-uid (fn [t] (textarea-keydown/press-key! t "Tab" 9 true)))
             :onUndo         #(move! refocus editing-uid (fn [_] (editing/undo!)))
             :onRedo         #(move! refocus editing-uid (fn [_] (rf/dispatch [:redo])))
             :onPageLink     #(type! "[" 219 2)
             :onCommand      #(type! "/" 191 1)
             :onDictate      (when dictates?
                               (fn []
                                 (when-let [target (target-textarea editing-uid)]
                                   (dictation/start! editing-uid
                                                     (subs (.-value target) 0 (.-selectionStart target))))))
             ;; Escape closes an open menu first; here the keyboard goes too.
             ;; In a comment that is edited Escape gives the change up, so there
             ;; only the focus goes.
             :onHideKeyboard (fn []
                               (rf/dispatch-sync [::inline-search.events/close! editing-uid])
                               (when-let [target (target-textarea editing-uid)]
                                 (if (editor-elements/cancellable? target)
                                   (.blur target)
                                   (textarea-keydown/press-key! target "Escape" 27 false))))}]))})))
