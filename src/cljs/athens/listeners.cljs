(ns athens.listeners
  (:require
    [athens.common-db :as common-db]
    [athens.common.utils :as common.utils]
    [athens.db :as db]
    [athens.editing :as editing]
    [athens.events.selection :as select-events]
    [athens.features.bottom-bar.core :as bottom-bar]
    [athens.features.graph.core :as graph]
    [athens.features.kept-edits.core :as kept-edits]
    [athens.features.right-sidebar.core :as right-sidebar]
    [athens.patterns :as patterns]
    [athens.router :as router]
    [athens.subs :as subs]
    [athens.subs.selection :as select-subs]
    [athens.util :as util]
    [athens.views.comments.core :as comments]
    [clojure.string :as string]
    [goog.events :as events]
    [re-frame.core :as rf :refer [dispatch dispatch-sync]]
    [re-frame.db :as rf-db]
    [re-frame.router :as rf-router])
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
  ;; to. See athens.views.blocks.textarea-keydown/textarea-key-down's own
  ;; docstring for the full reasoning (first fixed there).
  (let [selected-items (select-subs/items-value @rf-db/app-db)]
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
                   (dispatch [::select-events/clear]))
          (or bksp? delete?)  (do
                                (dispatch [::select-events/delete])
                                (dispatch [::select-events/clear]))
          tab? (do
                 (.preventDefault e)
                 (if shift
                   (dispatch [:unindent/multi {:uids selected-items}])
                   (dispatch [:indent/multi {:uids selected-items}])))
          (and shift up?) (dispatch [:selected/up selected-items])
          (and shift down?) (dispatch [:selected/down selected-items])
          (or up? down?) (do
                           (.preventDefault e)
                           (dispatch [::select-events/clear])
                           (if up?
                             (dispatch [:up (first selected-items) e])
                             (dispatch [:down (last selected-items) e]))))))))


(defn unfocus
  "Clears editing/uid when user clicks anywhere besides bullets, header, or on a block.
  Clears selected/items when user clicks somewhere besides a bullet point."
  [e]
  ;; Plain deref, not rf/subscribe - see multi-block-selection above.
  (let [db                   @rf-db/app-db
        selected-items?      (not-empty (select-subs/items-value db))
        editing-uid          (subs/editing-uid-value db)
        closest-block        (.. e -target (closest ".block-content"))
        closest-page-header  (.. e -target (closest ".page-header"))
        closest-bullet       (.. e -target (closest ".anchor"))
        ;; The slash-command menu (/task, /todo, ...) and the [[/# inline
        ;; search menu share this one Portal-rendered popover
        ;; (components/Block/Autocomplete.tsx) - #dropdown-menu was a stale
        ;; id nothing renders anymore (confirmed by grep: the only other
        ;; reference, textarea_keydown.cljs's own dropdown-item lookup, is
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
                                 closest-editing-bar closest-picker)]
    (when (and selected-items?
               (nil? (or closest-bullet closest-context-menu)))
      (dispatch [::select-events/clear]))
    (when (and (not closest)
               editing-uid)
      ;; Before this returns: a tap's mousedown and click arrive together, and
      ;; a queued event would blur what the click has just focused.
      (dispatch-sync [:editing/uid nil]))))


;; -- Hotkeys ------------------------------------------------------------


(defn key-down!
  [e]
  ;; Plain deref, not rf/subscribe - see multi-block-selection above.
  (let [db                    @rf-db/app-db
        {:keys [key-code
                ctrl
                meta
                shift
                alt]
         :as   destruct-keys} (util/destruct-key-down e)
        editing-uid           (subs/editing-uid-value db)
        window-uid            (or (router/current-route-uid-compat-value db)
                                  (when (= (router/current-route-name-value db) :home)
                                    ;; On daily notes, assume you're on the first note.
                                    (-> (subs/daily-notes-items-value db)
                                        first)))]
    (cond
      (and (nil? editing-uid)
           window-uid
           (= key-code KeyCodes.UP))     (dispatch [:editing/last-child window-uid])

      (and (nil? editing-uid)
           window-uid
           (= key-code KeyCodes.DOWN))   (dispatch [:editing/first-child window-uid])

      (util/navigate-key? destruct-keys) (condp = key-code
                                           KeyCodes.LEFT  (when (nil? editing-uid)
                                                            (.back js/window.history))
                                           KeyCodes.RIGHT (when (nil? editing-uid)
                                                            (.forward js/window.history))
                                           nil)
      (util/shortcut-key? meta ctrl)     (condp = key-code
                                           ;; cmd/ctrl+alt+M - comment on the
                                           ;; block being edited. Commenting had
                                           ;; no keyboard path at all: it was
                                           ;; reachable only by right-clicking a
                                           ;; bullet, where it sits last in the
                                           ;; menu, in an otherwise keyboard-first
                                           ;; product. Matches Linear's own
                                           ;; shortcut for the same action; the
                                           ;; unmodified cmd+M is deliberately left
                                           ;; alone (it minimises the window on
                                           ;; macOS).
                                           KeyCodes.M         (when (and alt editing-uid (comments/enabled?))
                                                                (.. e preventDefault)
                                                                (dispatch [:comment/show-editor
                                                                           editing-uid
                                                                           (common.utils/gen-block-uid)]))
                                           KeyCodes.K         (do
                                                                (dispatch [:athena/toggle])
                                                                (.. e preventDefault))
                                           KeyCodes.Z         (do
                                                                ;; Disable the default undo behaviour.
                                                                ;; Chrome has a textarea undo that does not behave like
                                                                ;; we want undo to behave.
                                                                (.. e preventDefault)
                                                                ;; Dispatch our custom undo/redo.
                                                                (if shift
                                                                  (dispatch [:redo])
                                                                  (editing/undo!)))
                                           KeyCodes.O         (do
                                                                ;; Disable the default "Open file..." behaviour.
                                                                ;; We use this for navigation instead.
                                                                (.. e preventDefault)
                                                                (when alt
                                                                  ;; When alt is also pressed, zoom out of current block page
                                                                  (when-let [parent-uid (->> [:block/uid (router/current-route-uid-value db)]
                                                                                             (common-db/get-parent-eid @db/dsdb)
                                                                                             second)]
                                                                    (router/navigate-uid parent-uid e))))
                                           KeyCodes.BACKSLASH (if shift
                                                                (right-sidebar/toggle!)
                                                                (dispatch [:left-sidebar/toggle]))
                                           KeyCodes.COMMA     (router/navigate :settings)
                                           KeyCodes.T         (util/toggle-10x)
                                           nil)
      alt                                (condp = key-code
                                           KeyCodes.D (do
                                                        (router/nav-daily-notes)
                                                        (.. e preventDefault))
                                           KeyCodes.G (router/navigate :graph)
                                           KeyCodes.A (router/navigate :pages)
                                           KeyCodes.T (dispatch [:theme/toggle])
                                           nil))))


;; -- Clipboard ----------------------------------------------------------

(defn unformat-double-brackets
  "https://github.com/ryanguill/roam-tools/blob/eda72040622555b52e40f7a28a14744bce0496e5/src/index.js#L336-L345"
  [s]
  (-> s
      (string/replace #"\[([^\[\]]+)\]\((\[\[|\(\()([^\[\]]+)(\]\]|\)\))\)" "$1")
      (string/replace #"\[\[([^\[\]]+)\]\]" "$1")))


(defn block-refs-to-plain-text
  "If there is a valid ((uid)), find the original block's string.
  If invalid ((uid)), no-op.
  TODO: If deep block ref, convert deep block ref to plain-text.

  Want to put this in athens.util, but circular dependency from athens.db"
  [s]
  (let [replacements (->> s
                          (re-seq #"\(\(([^\(\)]+)\)\)")
                          (map (fn [[orig-str match-str]]
                                 (let [eid (db/e-by-av :block/uid match-str)]
                                   (if eid
                                     [orig-str (str "((" (db/v-by-ea eid :block/string) "))")]
                                     [orig-str (str "((" match-str "))")])))))]
    (loop [replacements replacements
           s            s]
      (let [[orig-str replace-str] (first replacements)]
        (if (empty? replacements)
          s
          (recur (rest replacements)
                 (patterns/replace-text s orig-str replace-str)))))))


(defn blocks-to-clipboard-data
  "Four spaces per depth level."
  ([depth node]
   (blocks-to-clipboard-data depth node false))
  ([depth node unformat?]
   (let [{:block/keys [string
                       children
                       _header]} node
         left-offset             (apply str (repeat depth "    "))
         walk-children           (apply str (map #(blocks-to-clipboard-data (inc depth) % unformat?)
                                                 children))
         string                  (if unformat?
                                   (-> string
                                       unformat-double-brackets
                                       block-refs-to-plain-text)
                                   (block-refs-to-plain-text string))
         dash                    (if unformat? "" "- ")]
     (str left-offset dash string "\n" walk-children))))


(defn- all-here?
  "Whether all of these blocks is here. Says so when it is not: the clipboard can be
  filled only now, and would get a part."
  [uids]
  (or (graph/all-here? (map #(vector :tree (common-db/own-uid %)) uids))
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
  (let [uids (select-subs/items-value @rf-db/app-db)]
    (when (and (not-empty uids) (all-here? uids))
      (let [uids           (mapv common-db/own-uid uids)
            copy-data      (->> uids
                                (map #(common-db/get-block-document @db/dsdb [:block/uid %]))
                                (map #(blocks-to-clipboard-data 0 %))
                                (apply str))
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
  (let [uids (select-subs/items-value @rf-db/app-db)]
    (when (and (not-empty uids) (all-here? uids))
      (copy e)
      (dispatch [::select-events/delete]))))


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
      (let [typed-is          (editing/save-typed!)
            db                @rf-db/app-db
            ;; What is on this device is sent when the page is loaded again.
            kept?             #(and (not= :refused typed-is)
                                    (kept-edits/all-kept?)
                                    (empty? (.-queue ^js rf-router/event-queue)))
            ;; Text that was saved just now does not count for `synced` yet.
            synced?           (and (nil? typed-is) (subs/synced-value db) (empty? (:remote/own-edits db)))
            ;; See test/e2e/web-test.ts for details about this flag.
            e2e-ignore-save? (= (js/localStorage.getItem "E2E_IGNORE_SAVE") "true")]
        (cond
          (and (not synced?)
               (not (kept?))
               (not @force-leave)
               (not e2e-ignore-save?))
          (do
            ;; The browser blocks the confirm window during beforeunload, so
            ;; instead we always cancel unload and separately show a confirm window
            ;; that allows closing the window. A moment later, since the changes are
            ;; mostly on the device by then, and there is nothing to ask.
            (js/setTimeout
              #(when-not (kept?)
                 (dispatch [:confirm/js
                            (str "Athens hasn't finished saving yet. Athens is finished saving when the sync dot is green. "
                                 "Try refreshing or quitting again once the sync is complete. "
                                 "Press Cancel to wait, or OK to leave without saving (will cause data loss!).")
                            (fn []
                              (reset! force-leave true)
                              (js/window.close))
                            (fn [])]))
              500)
            (.. e preventDefault)
            (set! (.. e -returnValue) "Setting e.returnValue to string prevents exit for some browsers.")
            "Returning a string also prevents exit on other browsers.")

          :else
          (dispatch-sync [:remote/disconnect!]))))))


(defn- save-when-hidden
  "A phone closes a page that is not on screen without a word."
  []
  (when (= "hidden" (.-visibilityState js/document))
    (editing/save-typed!)))


(defn init
  []
  (events/listen js/document EventType.MOUSEDOWN unfocus)
  (events/listen js/window EventType.KEYDOWN multi-block-selection)
  (events/listen js/window EventType.KEYDOWN key-down!)
  (events/listen js/window EventType.COPY copy)
  (events/listen js/window EventType.CUT cut)
  (.addEventListener js/document "visibilitychange" save-when-hidden)
  (prevent-save))
