(ns athens.listeners
  (:require
    ["/components/utils/isTextField" :refer [isTextField]]
    [athens.common-db                   :as common-db]
    [athens.db                          :as db]
    [athens.features.ask.core           :as ask]
    [athens.features.bottom-bar.core    :as bottom-bar]
    [athens.features.comments.core      :as comments]
    [athens.features.copy-text.core     :as copy-text]
    [athens.features.dictation.core     :as dictation]
    [athens.features.editor.core        :as editor]
    [athens.features.graph.core         :as graph]
    [athens.features.link-offers.core   :as link-offers]
    [athens.features.outline.core       :as outline]
    [athens.features.pages.core :as pages]
    [athens.features.right-sidebar.core :as right-sidebar]
    [athens.features.shortcuts.core     :as shortcuts]
    [athens.features.sync.core          :as sync]
    [athens.features.themes.core        :as themes]
    [athens.lib.editor-elements.core    :as editor-elements]
    [athens.lib.embeds.core             :as embeds]
    [athens.router                      :as router]
    [athens.screen                      :as screen]
    [athens.subs                        :as subs]
    [athens.util                        :as util]
    [goog.events                        :as events]
    [re-frame.core                      :as rf :refer [dispatch dispatch-sync]]
    [re-frame.db                        :as rf-db])
  (:import
    (goog.events
      EventType
      KeyCodes)))


(defn multi-block-selection
  "When blocks are selected, handle various keypresses:
  - shift+up/down: increase/decrease selection.
  - enter: deselect and begin editing textarea
  - backspace: delete all blocks
  - up/down: change editing textarea
  - tab: indent/unindent blocks
  Can't use textarea-key-down because the textarea is no longer focused."
  [e]
  ;; A plain, one-off deref, not rf/subscribe - every handler in this
  ;; file is a goog.events/listen registration (see init below), never a
  ;; Reagent render pass, so there's no reaction for subscribe to attach
  ;; to. See athens.features.editor.impl.keydown/textarea-key-down's own
  ;; docstring for the full reasoning (first fixed there).
  (let [selected-items (outline/selected @rf-db/app-db)]
    (when (not-empty selected-items)
      (let [shift    (.. e -shiftKey)
            key-code (.. e -keyCode)
            enter?   (= key-code KeyCodes.ENTER)
            bksp?    (= key-code KeyCodes.BACKSPACE)
            up?      (= key-code KeyCodes.UP)
            down?    (= key-code KeyCodes.DOWN)
            tab?     (= key-code KeyCodes.TAB)
            delete?  (= key-code KeyCodes.DELETE)]
        (cond
          enter? (do
                   (dispatch [:editing/uid (first selected-items)])
                   (outline/clear-selection!))
          (or bksp? delete?)  (do
                                (outline/delete-selected!)
                                (outline/clear-selection!))
          tab? (do
                 (.preventDefault e)
                 (if shift
                   (outline/unindent! selected-items)
                   (outline/indent! selected-items)))
          (and shift up?) (dispatch [:selected/up selected-items])
          (and shift down?) (dispatch [:selected/down selected-items])
          (or up? down?) (do
                           (.preventDefault e)
                           (outline/clear-selection!)
                           (if up?
                             (dispatch [:up (first selected-items) e])
                             (dispatch [:down (last selected-items) e]))))))))


(defn unfocus
  "Clears editing/uid when user clicks anywhere besides bullets, header, or on a block.
  Clears selected/items when user clicks somewhere besides a bullet point."
  [e]
  ;; Plain deref, not rf/subscribe - see multi-block-selection above.
  (let [db                   @rf-db/app-db
        selected-items?      (not-empty (outline/selected db))
        editing-uid          (subs/editing-uid-value db)
        closest-block        (.. e -target (closest ".block-content"))
        closest-page-header  (.. e -target (closest ".page-header"))
        closest-bullet       (.. e -target (closest ".anchor"))
        ;; The slash-command menu (/task, /todo, ...) and the [[/# inline
        ;; search menu share this one Portal-rendered popover
        ;; (components/Block/Autocomplete.tsx) - #dropdown-menu was a stale
        ;; id nothing renders anymore (confirmed by grep: the only other
        ;; reference, features/editor/impl/keydown.cljs's own dropdown-item lookup, is
        ;; itself dead for the same reason), so a mouse click inside the
        ;; menu was being treated as "outside the block" and force-blurring
        ;; whatever had just been focused - confirmed live, selecting
        ;; "Task" via mouse click left focus on <body> instead of the new
        ;; task's title, while keyboard selection (never firing mousedown)
        ;; worked fine.
        closest-dropdown     (.. e -target (closest ".autocomplete-popover"))
        closest-context-menu (.. e -target (closest ".app-context-menu"))
        ;; A property picker's list is portalled out of its block.
        closest-picker       (.. e -target (closest "[data-scope=\"combobox\"]"))
        ;; The editing bar acts on the block being edited.
        closest-editing-bar  (bottom-bar/in-editing-bar? (.-target e))
        closest              (or closest-block closest-page-header closest-dropdown closest-context-menu
                                 closest-editing-bar closest-picker
                                 (dictation/in-controls? (.-target e))
                                 (link-offers/in-card? (.-target e)))]
    (when (and selected-items?
               (nil? (or closest-bullet closest-context-menu)))
      (outline/clear-selection!))
    (when (and (not closest)
               editing-uid)
      ;; Before this returns: a tap's mousedown and click arrive together, and
      ;; a queued event would blur what the click has just focused.
      (dispatch-sync [:editing/uid nil]))))


;; -- Hotkeys ------------------------------------------------------------


(defn- covered?
  "Is a dialog or a menu open over the page?"
  []
  (some? (.querySelector js/document "[role=dialog][data-state=open], [role=menu][data-state=open], .autocomplete-popover")))


(defn- in-other-field?
  "Does someone type in a field that is not a block?"
  [^js e]
  (let [element (.-target e)]
    (and (isTextField element)
         (not (editor-elements/block-editor? element)))))


(defn- dictate!
  "What the shortcut of dictation does. It can end one from everywhere."
  [^js e]
  (when (dictation/enabled? @rf-db/app-db)
    (.preventDefault e)
    (when-not (or (.. e -event_ -repeat)
                  (and (nil? (dictation/stage @rf-db/app-db))
                       (or (covered?) (in-other-field? e))))
      (dictation/press!))))


(defn- gives-up-dictation?
  "Does this Escape end the dictation? One in a field or menu is for that, and what
  was said to the end is not lost by habit."
  [^js e]
  (let [db @rf-db/app-db]
    (and (= KeyCodes.ESC (.-keyCode e))
         (#{:asking :listening} (dictation/stage db))
         (not (isTextField (.-target e)))
         (empty? (outline/selected db))
         (not (covered?)))))


(defn key-down!
  [e]
  ;; Plain deref, not rf/subscribe - see multi-block-selection above.
  (let [db                    @rf-db/app-db
        {:keys [key-code]
         :as   destruct-keys} (util/destruct-key-down e)
        editing-uid           (subs/editing-uid-value db)
        window-uid            (or (router/current-route-uid-compat-value db)
                                  (when (= (router/current-route-name-value db) :home)
                                    ;; On daily notes, assume you're on the first note.
                                    (pages/first-day db)))
        shortcut              (shortcuts/pressed destruct-keys)]
    (cond
      (and (nil? editing-uid)
           window-uid
           (= key-code KeyCodes.UP))     (dispatch [:editing/last-child window-uid])

      (and (nil? editing-uid)
           window-uid
           (= key-code KeyCodes.DOWN))   (dispatch [:editing/first-child window-uid])

      (gives-up-dictation? e)          (dictation/cancel!)

      :else
      (case shortcut
        :dictate               (dictate! e)
        :back                  (when (nil? editing-uid)
                                 (.back js/window.history))
        :forward               (when (nil? editing-uid)
                                 (.forward js/window.history))
        ;; Comments on the block that is edited.
        :comment               (when (and editing-uid (comments/enabled?))
                                 (.. e preventDefault)
                                 (comments/compose! (embeds/own-uid editing-uid)))
        :search                (do
                                 (dispatch [:athena/toggle])
                                 (.. e preventDefault))
        ;; Without it the keys stay those of the browser.
        :ask                   (when (ask/enabled? db)
                                 (dispatch [:athena/toggle-ask])
                                 (.. e preventDefault))
        (:undo :redo)          (do
                                 ;; Disable the default undo behaviour.
                                 ;; Chrome has a textarea undo that does not behave like
                                 ;; we want undo to behave.
                                 (.. e preventDefault)
                                 ;; Dispatch our custom undo/redo.
                                 (if (= :redo shortcut)
                                   (dispatch [:redo])
                                   (editor/move! :undo)))
        (:open-link :zoom-out) (do
                                 ;; Disable the default "Open file..." behaviour.
                                 ;; We use this for navigation instead.
                                 (.. e preventDefault)
                                 (when (= :zoom-out shortcut)
                                   (when-let [parent-uid (->> [:block/uid (router/current-route-uid-value db)]
                                                              (common-db/get-parent-eid @db/dsdb)
                                                              second)]
                                     (router/navigate-uid parent-uid e))))
        :right-sidebar         (right-sidebar/toggle!)
        :left-sidebar          (when (or (screen/narrow?) (some #{:left} (vals (themes/layout))))
                                 (dispatch [:left-sidebar/toggle]))
        :settings              (router/navigate :settings)
        :developer-tools       (util/toggle-10x)
        :daily-notes           (do
                                 (pages/open-days! (router/current-route-uid-value db))
                                 (.. e preventDefault))
        :graph                 (router/navigate :graph)
        :all-pages             (router/navigate :pages)
        :theme                 (dispatch [:theme/toggle])
        nil))))


;; -- Clipboard ----------------------------------------------------------

(defn- all-here?
  "Whether all of these blocks is here. Says so when it is not: the clipboard can be
  filled only now, and would get a part."
  [uids]
  (or (graph/all-here? (map #(vector :tree (embeds/own-uid %)) uids))
      (do (util/toast (clj->js {:id          "not-copied"
                                :status      "warning"
                                :title       "Not copied: a part of this is not here yet"
                                :description "Try again when the page has loaded."}))
          false)))


(defn copy
  "If blocks are selected, copy blocks as markdown list.
  Use -event_ because goog events quirk "
  [^js e]
  ;; Plain deref, not rf/subscribe - see multi-block-selection above.
  (let [uids (outline/selected @rf-db/app-db)]
    (when (and (not-empty uids) (all-here? uids))
      (let [uids           (mapv embeds/own-uid uids)
            copy-data      (copy-text/markdown uids)
            clipboard-data (.. e -event_ -clipboardData)
            copied-blocks  (mapv
                             #(common-db/get-internal-representation  @db/dsdb [:block/uid %])
                             uids)]

        (doto clipboard-data
          (.setData "text/plain" copy-data)
          (.setData "application/athens-representation" (pr-str copied-blocks))
          (.setData "application/athens" (pr-str {:uids uids})))
        (.preventDefault e)))))


(defn cut
  "Cut is essentially copy AND delete selected blocks"
  [^js e]
  ;; Plain deref, not rf/subscribe - see multi-block-selection above.
  (let [uids (outline/selected @rf-db/app-db)]
    (when (and (not-empty uids) (all-here? uids))
      (copy e)
      (outline/delete-selected!))))


(def force-leave (atom false))


(defn prevent-save
  "Google Closure's events/listen isn't working for some reason anymore.

  beforeunload is called before unload, where the window would be redirected/refreshed/quit.
  https://developer.mozilla.org/en-US/docs/Web/API/Window/beforeunload_event "
  []
  (js/window.addEventListener
    EventType.BEFOREUNLOAD
    (fn [e]
      ;; Plain deref, not rf/subscribe - see multi-block-selection above.
      (let [typed-is          (editor/save-typed!)
            db                @rf-db/app-db
            ;; Text that was saved just now does not count for the server yet.
            safe?             (and (not= :refused typed-is) (sync/safe-to-leave? db (some? typed-is)))
            ;; See test/e2e/web-test.ts for details about this flag.
            e2e-ignore-save? (= (js/localStorage.getItem "E2E_IGNORE_SAVE") "true")]
        (cond
          (and (not safe?)
               (not @force-leave)
               (not e2e-ignore-save?))
          (do
            ;; The browser blocks the confirm window during beforeunload, so
            ;; instead we always cancel unload and separately show a confirm window
            ;; that allows closing the window. A moment later, since the changes are
            ;; mostly on the device by then, and there is nothing to ask.
            (js/setTimeout
              ;; What is on this device is sent when the page is loaded again.
              #(when-not (and (not= :refused typed-is) (sync/safe-to-leave? @rf-db/app-db true))
                 (dispatch [:confirm/js
                            (str "Athens doesn't know yet that your last changes are saved. "
                                 "Press Cancel to stay, and try again in a moment. "
                                 "Press OK to leave anyway. You can lose them.")
                            (fn []
                              (reset! force-leave true)
                              (js/window.close))
                            (fn [])]))
              500)
            (.. e preventDefault)
            (set! (.. e -returnValue) "Setting e.returnValue to string prevents exit for some browsers.")
            "Returning a string also prevents exit on other browsers.")

          :else
          (dispatch-sync (sync/disconnect)))))))


(defn- save-when-hidden
  "A phone closes a page that is not on screen without a word."
  []
  (when (= "hidden" (.-visibilityState js/document))
    (editor/save-typed!)))


(defn init
  []
  (events/listen js/document EventType.MOUSEDOWN unfocus)
  (events/listen js/window EventType.KEYDOWN multi-block-selection)
  (events/listen js/window EventType.KEYDOWN key-down!)
  (events/listen js/window EventType.COPY copy)
  (events/listen js/window EventType.CUT cut)
  (.addEventListener js/document "visibilitychange" save-when-hidden)
  (prevent-save))
