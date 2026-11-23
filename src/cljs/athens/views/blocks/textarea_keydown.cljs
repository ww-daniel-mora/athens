(ns athens.views.blocks.textarea-keydown
  (:require
    ["/components/Icons/Icons" :refer [TimeNowIcon PersonIcon CheckboxIcon CalendarNowIcon CalendarTomorrowIcon CalendarYesterdayIcon BlockEmbedIcon TemplateIcon HTMLEmbedIcon YoutubeIcon LinkIcon FilterIcon]]
    [athens.common-db :as common-db]
    [athens.common.utils :as common.utils]
    [athens.dates :as dates]
    [athens.db :as db]
    [athens.events.inline-search :as inline-search.events]
    [athens.events.selection :as select-events]
    [athens.patterns :as patterns]
    [athens.router :as router]
    [athens.self-hosted.presence.subs :as presence.subs]
    [athens.subs :as app-subs]
    [athens.subs.inline-search :as inline-search.subs]
    [athens.subs.selection :as select-subs]
    [athens.types.query.handlers :as query-handlers]
    [athens.types.tasks.creation]
    [athens.types.tasks.handlers :as task-handlers]
    [athens.types.user-types.creation]
    [athens.types.user-types.db :as types-db]
    [athens.types.user-types.handlers :as type-handlers]
    [athens.util :as util :refer [scroll-if-needed get-caret-position shortcut-key?]]
    [athens.views.blocks.internal-representation :as internal-representation]
    [athens.views.pages.settings :as settings]
    [clojure.string :refer [replace-first blank? includes? lower-case]]
    [goog.dom :refer [getElement]]
    [goog.dom.selection :refer [setStart setEnd getText setCursorPosition getEndPoints]]
    [goog.events.KeyCodes :refer [isCharacterKey]]
    [goog.functions :refer [throttle]]
    [re-frame.core :as rf]
    [re-frame.db :as rf-db]
    [reagent.core :as r])
  (:import
    (goog.events
      KeyCodes)))


;; Event Helpers


(defn modifier-keys
  [e]
  (let [shift (.. e -shiftKey)
        meta (.. e -metaKey)
        ctrl (.. e -ctrlKey)
        alt (.. e -altKey)]
    {:shift shift :meta meta :ctrl ctrl :alt alt}))


(defn get-end-points
  [target]
  (js->clj (getEndPoints target)))


(defn set-cursor-position
  [target idx]
  (setCursorPosition target idx))


(defn destruct-target
  "Get the current value of a textarea (`:value`) and
   the start (`:start`) and end (`:end`) index of the selection.
   Furthermore, split the selection into three parts:
   text before the selection (`:head`),
   the selection itself (`:selection`),
   and text after the selection (`:tail`)."
  [target]
  (let [value (.. target -value)
        [start end] (get-end-points target)
        selection (getText target)
        head (subs value 0 start)
        tail (subs value end)]
    (merge {:value value}
           {:start start :end end}
           {:head head :tail tail}
           {:selection selection})))


(defn destruct-key-down
  [e]
  (let [key (.. e -key)
        key-code (.. e -keyCode)
        target (.. e -target)
        value (.. target -value)
        event {:key key :key-code key-code :target target :value value}
        modifiers (modifier-keys e)
        target-data (destruct-target target)]
    (merge modifiers
           event
           target-data)))


(def ARROW-KEYS
  #{KeyCodes.UP
    KeyCodes.LEFT
    KeyCodes.DOWN
    KeyCodes.RIGHT})


(defn arrow-key-direction
  [e]
  (contains? ARROW-KEYS (.. e -keyCode)))


;; Dropdown: inline-search and slash commands
;; TODO: some expansions require caret placement after
(defn slash-options
  "Takes db explicitly (a plain value, not a subscription) because this
  is only ever called from the imperative DOM-keydown chain rooted at
  textarea-key-down, never from a Reagent render pass - see that
  function's own docstring, and athens.subs/feature-flags-value's, for
  why calling rf/subscribe here would warn (and leak)."
  [db]
  (cond->
    ;; Same data model either way (see the Tasks-unification plan - a todo
    ;; is just a task assigned to yourself with no due date), but two real
    ;; entry points, not one: /todo is the fast path (title only, no
    ;; tab-through), always available regardless of the :tasks flag,
    ;; matching how the plain checkbox has always worked. /task is the
    ;; full tab-through flow, only offered when the flag is on - no point
    ;; surfacing fields the collapsed view won't even show afterward with
    ;; it off (see task-el's show-*? bindings in types/tasks/view.cljs).
    [["Todo"          CheckboxIcon :create-todo "cmd-enter" nil]]

    (:tasks (app-subs/feature-flags-value db))
    (conj ["Task" CheckboxIcon :create-task "cmd-enter" nil])

    ;; A query block is a direct conversion - its config properties are
    ;; written at creation (see
    ;; athens.types.query.handlers/convert-block-to-query!), so there's
    ;; no tab-through creation mode to enter.
    (:queries (app-subs/feature-flags-value db))
    (conj ["Query" FilterIcon :create-query nil nil])

    true
    (into [["Current Time"  TimeNowIcon (fn [] (.. (js/Date.) (toLocaleTimeString [] (clj->js {"timeStyle" "short"})))) nil nil]
           ["Today"         CalendarNowIcon (fn [] (str "[[" (:title (dates/get-day 0)) "]] ")) nil nil]
           ["Tomorrow"      CalendarTomorrowIcon (fn [] (str "[[" (:title (dates/get-day -1)) "]]")) nil nil]
           ["Yesterday"     CalendarYesterdayIcon (fn [] (str "[[" (:title (dates/get-day 1)) "]]")) nil nil]
           ["YouTube Embed" YoutubeIcon "{{[[youtube]]: }}" nil 2]
           ["iframe Embed"  HTMLEmbedIcon "{{iframe: }}" nil 2]
           ["Block Embed"   BlockEmbedIcon "{{[[embed]]: (())}}" nil 4]
           ["Template"      TemplateIcon ";;" nil nil]
           ["Property"      TemplateIcon "::" nil nil]
           (let [username (:username (presence.subs/current-user-value db))]
             [(str "Me (" username ")") PersonIcon (fn [] (str "[[" username "]]")) nil nil])
           ;; :upload-attachment is a sentinel, not a string/fn expansion
           ;; like every other entry - handled as a special case in
           ;; auto-complete-slash, since a file upload is inherently async
           ;; (opens a native file picker, then a network round-trip) and
           ;; can't produce a string synchronously the way every other
           ;; slash command does.
           ["Attachment" LinkIcon :upload-attachment nil nil]])

    ;; User-defined types (ADR-0008): every type page is a slash command,
    ;; listed after the built-ins under its own section label (the 6th
    ;; element, read by autocomplete-slash's renderer). A plain dsdb
    ;; deref, not a subscription - this runs outside render.
    true
    (into (map (fn [title] [title TemplateIcon [:create-typed title] nil nil "Your types"]))
          (types-db/all-types @db/dsdb))))


;; [ "Block Embed" #(str "[[" (:title (dates/get-day 1)) "]]")]
;; [DateRange "Date Picker"]
;; [ExposurePlus1 "Word Count"]


(defn filter-slash-options
  [db query]
  (if (blank? query)
    (slash-options db)
    (filterv (fn [[text]]
               (includes? (lower-case text) (lower-case query)))
             (slash-options db))))


(defn search-or-create-node-title
  [query]
  (let [results (db/search-in-node-title query)
        create  (if (and (seq query)
                         (not (some #(= query (:node/title %)) results)))
                  [{:text (str "Create property: " query)}]
                  [])]
    (into create results)))


(defn update-query
  "Used by backspace and write-char.
  write-char appends key character. Pass empty string during backspace.
  query-start is determined by doing a greedy regex find up to head.
  Head goes up to the text caret position."
  [db block-uid head key type]
  (let [query-fn        (case type
                          :block db/search-in-block-content
                          :page db/search-in-node-title
                          :hashtag db/search-in-node-title
                          :template db/search-in-block-content
                          :property search-or-create-node-title
                          :slash #(filter-slash-options db %))
        regex           (case type
                          :block #"(?s).*\(\("
                          :page #"(?s).*\[\["
                          :hashtag #"(?s).*#"
                          :template #"(?s).*;;"
                          :property #"(?s)[^:]*::"
                          :slash #"(?s).*/")
        find            (re-find regex head)
        query-start-idx (count find)
        new-query       (str (subs head query-start-idx) key)
        results         (query-fn new-query)]
    (if (and (= type :slash) (empty? results))
      (rf/dispatch-sync [::inline-search.events/set-state! block-uid
                         {:type nil :index 0 :results [] :query new-query}])
      (rf/dispatch-sync [::inline-search.events/set-state! block-uid
                         {:type type :index 0 :results results :query new-query}]))))


;; https://developer.mozilla.org/en-US/docs/Web/API/Document/execCommand
;; textarea setval will lose ability to undo/redo

;; execCommand is obsolete: be wary that a future browser could drop support
;; for it, since there's no bundled/pinned Chromium version to rely on anymore.
(defn replace-selection-with
  "replace the current selection with `new-text`"
  [new-text]
  (.execCommand js/document "insertText" false new-text))


(defn set-selection
  "select text from `start` to `end` in the textarea `target`"
  [target start end]
  (setStart target start)
  (setEnd target end))


(defn open-attachment-picker!
  "Opens a native file picker via a transient, never-mounted <input
  type=file> (same DOM-API idiom import/roam.cljs already uses for its
  own file picker, minus that one's FileReader step - cljs-http's
  :multipart-params accepts a raw js/File directly). On selection,
  dispatches [:upload-attachment file target idx] - events.cljs owns the
  actual upload/insert, this is purely the picker-opening mechanics."
  [_block-uid target idx]
  (let [input (.createElement js/document "input")]
    (set! (.-type input) "file")
    (set! (.-accept input) "image/png,image/jpeg,image/gif,application/pdf")
    (.addEventListener input "change"
                       (fn [e]
                         (when-let [file (aget (.. e -target -files) 0)]
                           (rf/dispatch [:upload-attachment file target idx]))))
    (.click input)))


(defn replace-range!
  "Splices `new-text` into `value` between `start` and `end`, driving the
  block's native textarea and mirrors that exact value through update-fn.
  Native input owns ordinary editor drafts, so changing only a Reagent atom
  would leave autocomplete and the visible field with different values.
  Conversely, changing only the DOM would leave save/command handlers stale.
  Updating both at this boundary keeps one explicit value transition without
  relying on deprecated document.execCommand or a later render to reconcile
  the two."
  [{:keys [update-fn]} target value start end new-text cursor-pos]
  (let [next-value (str (subs value 0 start) new-text (subs value end))]
    (set! (.-value target) next-value)
    (update-fn next-value)
    (when cursor-pos
      (set-cursor-position target cursor-pos))))


;; 1- if no results, just hide slash commands so this doesnt get triggered
;; 2- if results, do find and replace properly
(defn auto-complete-slash
  ;; this signature is called to process keyboard events.
  ([db block-uid state-hooks e]
   (let [target (.. e -target)
         inline-search-index (inline-search.subs/index-value db block-uid)
         inline-search-results (inline-search.subs/results-value db block-uid)
         item (nth inline-search-results inline-search-index)]
     (auto-complete-slash db block-uid state-hooks target item)))
  ;; here comes the autocompletion logic itself,
  ;; independent of the input method the user used.
  ;; `expansion` is the identifier of the page or block
  ;; (i.e., UID of block or title of page) that shall be
  ;; inserted. db is unused here (this arity never needs derived state),
  ;; but is threaded through anyway - both arities take 4 positional args
  ;; otherwise, which cljs's arity dispatch can't disambiguate.
  ([_db block-uid state-hooks target item]
   (let [{:keys [start head value]} (destruct-target target)
         [caption _ expansion _ pos] item
         ;; the regex is evaluated greedily, yielding the last
         ;; occurrence in head (head = text up to cursor)
         start-idx (dec (count (re-find #"(?s).*/" head)))]
     (rf/dispatch [::inline-search.events/close! block-uid])

     (cond
       (= expansion :upload-attachment)
       (do
         ;; Clear the "/attachment" trigger text now, synchronously -
         ;; nothing else about this command can complete synchronously
         ;; (opens a native file picker, then uploads over the network),
         ;; unlike every other slash command below.
         (replace-range! state-hooks target value start-idx start "" start-idx)
         (open-attachment-picker! block-uid target start-idx))

       (or (= expansion :create-task) (= expansion :create-todo))
       (do
         ;; Clear the "/task" or "/todo" trigger text now, synchronously -
         ;; task creation dispatches real ops and hands off to the inline
         ;; creation mode next, not a plain string expansion. The block has
         ;; no meaningful string yet (it's about to become a fresh task
         ;; shell, title empty), so there's nothing to strip/carry over -
         ;; see athens.types.tasks.handlers/convert-block-to-task!. Both
         ;; entry points create the exact same [[athens/task]] entity -
         ;; only the creation-mode :mode differs (:full tab-through fields
         ;; vs :minimal title-only), see athens.types.tasks.creation and
         ;; task-creating-el in types/tasks/view.cljs.
         (replace-range! state-hooks target value start-idx start "" start-idx)
         (when-let [title-uid
                    (task-handlers/convert-block-to-task!
                      {:block/uid block-uid :block/string ""}
                      (task-handlers/self-assignee-ref))]
           (rf/dispatch-sync [:tasks.creation/start!
                              block-uid
                              (if (= expansion :create-task) :full :minimal)
                              title-uid])))

       (and (vector? expansion) (= :create-typed (first expansion)))
       (do
         ;; Remove the "/Type" trigger, then convert with the cleaned text
         ;; saved in the same event (convert-block-to-type-event), applied
         ;; synchronously so the next keystroke lands in the typed block's
         ;; editor. Creation mode follows: the cursor stays in the title and
         ;; Tab walks the type's slots (athens.types.user-types.creation).
         ;; The editor remounts for the new renderer, so focus is
         ;; re-requested.
         (replace-range! state-hooks target value start-idx start "" start-idx)
         (rf/dispatch-sync [:typed.creation/start! block-uid])
         (type-handlers/convert-block-to-type! block-uid (second expansion) @(:read-value state-hooks))
         (rf/dispatch [:editing/uid block-uid]))

       (= expansion :create-query)
       (do
         ;; Clear the "/query" trigger text now, synchronously - same
         ;; reasoning as :create-task/:create-todo above. There's no
         ;; creation-mode UI to hand off to afterward, so this is just
         ;; the direct conversion.
         (replace-range! state-hooks target value start-idx start "" start-idx)
         (query-handlers/convert-block-to-query! {:block/uid block-uid}))

       :else
       (let [expand (if (fn? expansion) (expansion) expansion)
             ;; When `pos` isn't given, this matches where native
             ;; execCommand insertion used to leave the cursor for free -
             ;; right after the inserted text - since a controlled-value
             ;; update doesn't move the cursor on its own.
             new-idx (+ start-idx (count expand) (- (or pos 0)))]
         (replace-range! state-hooks target value start-idx start expand new-idx)
         (when pos
           (when (= caption "Block Embed")
             (rf/dispatch [::inline-search.events/set-type! block-uid :block])
             (rf/dispatch [::inline-search.events/clear-results! block-uid])
             (rf/dispatch [::inline-search.events/clear-query! block-uid])))
         (when (= caption "Template")
           (rf/dispatch [::inline-search.events/set-type! block-uid :template])
           (rf/dispatch [::inline-search.events/clear-results! block-uid])
           (rf/dispatch [::inline-search.events/clear-query! block-uid]))
         (when (= caption "Property")
           (rf/dispatch [::inline-search.events/set-type! block-uid :property])
           (rf/dispatch [::inline-search.events/clear-results! block-uid])
           (rf/dispatch [::inline-search.events/clear-query! block-uid])))))))


;; see `auto-complete-slash` for how this arity-overloaded
;; function is used.
(defn auto-complete-hashtag
  ([db block-uid state-hooks e]
   (let [inline-search-index (inline-search.subs/index-value db block-uid)
         inline-search-results (inline-search.subs/results-value db block-uid)
         target (.. e -target)
         {:keys [node/title block/uid]} (nth inline-search-results inline-search-index nil)
         expansion (or title uid)]
     (auto-complete-hashtag db block-uid state-hooks target expansion)))

  ;; db unused - threaded through only to disambiguate arity dispatch
  ;; from the 4-arg keyboard-event arity above, same reasoning as
  ;; auto-complete-slash's second arity.
  ([_db block-uid state-hooks target expansion]
   (let [{:keys [start head value]} (destruct-target target)
         start-idx (count (re-find #"(?s).*#" head))]
     (if (nil? expansion)
       (rf/dispatch [::inline-search.events/close! block-uid])
       (let [expand (str "[[" expansion "]]")]
         (replace-range! state-hooks target value start-idx start expand (+ start-idx (count expand)))
         (rf/dispatch [::inline-search.events/close! block-uid]))))))


;; see `auto-complete-slash` for how this arity-overloaded
;; function is used.
(defn auto-complete-inline
  ([db block-uid state-hooks e]
   (let [inline-search-index (inline-search.subs/index-value db block-uid)
         inline-search-results (inline-search.subs/results-value db block-uid)
         ;; (nth results (or index 0) nil) returns the index-th result
         ;; If (= index nil) or index is out of bounds, returns nil
         ;; For example, index can be nil if (= results [])
         {:keys [node/title block/uid]} (nth inline-search-results (or inline-search-index 0) nil)
         target (.. e -target)
         expansion    (or title uid)]
     (auto-complete-inline db block-uid state-hooks target expansion)))

  ([db block-uid state-hooks target expansion]
   (let [query (inline-search.subs/query-value db block-uid)
         {:keys [end value]} (destruct-target target)
         query        (patterns/escape-str query)
         new-cursor-pos (+ end
                           (- (count query))
                           ;; Add the expansion count if we have it, but if we
                           ;; don't just add back the query itself so the cursor
                           ;; doesn't move back.
                           (count (or expansion
                                      query))
                           2)]

     ;; assumption: cursor or selection is immediately before the closing brackets
     (if (not (nil? expansion))
       (replace-range! state-hooks target value (- end (count query)) end expansion new-cursor-pos)
       (r/after-render #(set-cursor-position target new-cursor-pos)))
     (rf/dispatch [::inline-search.events/close! block-uid]))))


;; see `auto-complete-slash` for how this arity-overloaded
;; function is used.
(defn auto-complete-template
  ([db block-uid {:as state-hooks} e]
   (let [inline-search-index (inline-search.subs/index-value db block-uid)
         inline-search-results (inline-search.subs/results-value db block-uid)
         target (.. e -target)
         {:keys [block/uid]} (nth inline-search-results inline-search-index nil)
         expansion uid]
     (auto-complete-template db block-uid state-hooks target expansion)))

  ;; db unused - threaded through only to disambiguate arity dispatch,
  ;; same reasoning as auto-complete-slash's second arity.
  ([_db block-uid {:keys [read-value] :as state-hooks} target expansion]
   (let [{:keys [start head value]} (destruct-target target)
         start-idx (count (re-find #"(?s).*;;" head))
         source-ir (->> [:block/uid expansion]
                        (common-db/get-internal-representation @db/dsdb)
                        :block/children)
         target-ir (->> source-ir
                        internal-representation/new-uids-map
                        (internal-representation/update-uids source-ir)
                        (into []))]
     (if (or (nil? expansion)
             (nil? target-ir))
       (rf/dispatch [::inline-search.events/close! block-uid])
       (do
         (replace-range! state-hooks target value (- start-idx 2) start "" (- start-idx 2))
         (rf/dispatch [:paste-internal block-uid @read-value target-ir])
         (rf/dispatch [::inline-search.events/close! block-uid]))))))


;; see `auto-complete-slash` for how this arity-overloaded
;; function is used.
(defn auto-complete-property
  ([db block-uid {:as state-hooks} e]
   (let [inline-search-index (inline-search.subs/index-value db block-uid)
         inline-search-results (inline-search.subs/results-value db block-uid)
         target (.. e -target)
         {:keys [block/uid]} (nth inline-search-results inline-search-index nil)
         expansion uid]
     (auto-complete-property db block-uid state-hooks target expansion)))

  ([db block-uid {:keys [read-value] :as state-hooks} target expansion]
   (let [{:keys [start head end value]} (destruct-target target)
         start-idx (count (re-find #"(?s)[^:]*::" head))
         parent-uid (->> [:block/uid block-uid]
                         (common-db/get-parent @db/dsdb)
                         :block/uid)
         query (inline-search.subs/query-value db block-uid)
         title (or (common-db/get-page-title @db/dsdb expansion) query)]
     (if (or (empty? title)
             (nil? parent-uid))
       (rf/dispatch [::inline-search.events/close! block-uid])
       (do
         (replace-range! state-hooks target value (- start-idx 2) start "" (- start-idx 2))
         (rf/dispatch [:block/move {:source-uid block-uid
                                 :target-uid parent-uid
                                 :target-rel {:page/title title}
                                 :local-string (str (subs @read-value 0 start-idx)
                                                    (subs @read-value end))}])
         (rf/dispatch [::inline-search.events/close! block-uid]))))))


;; Arrow Keys


(defn block-start?
  [e]
  (let [[start _] (get-end-points (.. e -target))]
    (zero? start)))


(defn block-end?
  [e]
  (let [{:keys [value end]} (destruct-key-down e)]
    (= end (count value))))


(defn dec-cycle
  [min max idx]
  (if (<= idx min)
    max
    (dec idx)))


(defn inc-cycle
  [min max idx]
  (if (>= idx max)
    min
    (inc idx)))


(defn cycle-list
  "If user has slash menu or inline search dropdown open:
  - pressing down increments index
  - pressing up decrements index
  0 is typically min index
  max index is collection length minus 1"
  [min max idx up? down?]
  (let [f (cond up? dec-cycle
                down? inc-cycle)]
    (f min max idx)))


(defn max-idx
  [coll]
  (-> coll count dec))


(defn handle-arrow-key
  [db e uid {:keys [keyboard-navigation?
                    navigation-uid]
             :or   {keyboard-navigation? true}
             :as   _state-hooks}
   caret-position]
  (let [{:keys [key-code
                shift
                meta
                ctrl
                target
                selection]} (destruct-key-down e)
        selection?          (not (blank? selection))
        start?              (block-start? e)
        end?                (block-end? e)
        type                (inline-search.subs/type-value db uid)
        results             (inline-search.subs/results-value db uid)
        index               (inline-search.subs/index-value db uid)
        textarea-height      (.. target -offsetHeight) ; this height is accurate, but caret-position height is not updating
        {:keys [top height]} @caret-position
        rows                 (js/Math.round (/ textarea-height height))
        row                  (js/Math.ceil (/ top height))
        top-row?             (= row 1)
        bottom-row?          (= row rows)
        up?                  (= key-code KeyCodes.UP)
        down?                (= key-code KeyCodes.DOWN)
        left?                (= key-code KeyCodes.LEFT)
        right?               (= key-code KeyCodes.RIGHT)
        [char-offset _]      (get-end-points target)]

    (cond
      ;; Shift: select block if leaving block content boundaries (top or bottom rows). Otherwise select textarea text (default)
      shift (cond
              left?                        nil
              right?                       nil
              (or (and up? top-row?)
                  (and down? bottom-row?)) (do
                                             (.. target blur)
                                             (rf/dispatch [::select-events/add-item uid (cond
                                                                                       up?   :first
                                                                                       down? :last)])))

      ;; Control (Command on mac): fold or unfold blocks
      (shortcut-key? meta ctrl)
      (cond
        left?          nil
        right?         nil
        (or up? down?) (let [[uid _]        (db/uid-and-embed-id uid)
                             new-open-state (cond
                                              up?   false
                                              down? true)
                             event          [:block/open {:block-uid uid
                                                          :open?     new-open-state}]]
                         (.. e preventDefault)
                         (rf/dispatch event)))

      ;; Type, one of #{:slash :block :page}: If slash commands or inline search is open, cycle through options
      type (cond
             (or left? right?) (do
                                 (rf/dispatch [::inline-search.events/close! uid])
                                 (rf/dispatch [::inline-search.events/set-index! uid 0]))
             (or up? down?)    (let [cur-index    index
                                     min-index    0
                                     max-index    (max-idx results)
                                     next-index   (cycle-list min-index max-index cur-index up? down?)
                                     container-el (getElement "dropdown-menu")
                                     target-el    (getElement (str "dropdown-item-" next-index))]
                                 (.. e preventDefault)
                                 (rf/dispatch-sync [::inline-search.events/set-index! uid next-index])
                                 (scroll-if-needed target-el container-el)))

      selection? nil

      ;; Else: navigate across blocks
      ;; FIX: always navigates up or down for header because get-caret-position for some reason returns the wrong value for top

      ;; going LEFT at **0th index** should always go to **last index** of block **above**
      ;; last index is special - always go to last index when going up or down


      (or (and left? start?)
          (and up? end?)) (when keyboard-navigation?
                            (.. e preventDefault)
                            (rf/dispatch [:up (or navigation-uid uid) :end]))

      (and down? end?) (when keyboard-navigation?
                         (.. e preventDefault)
                         (rf/dispatch [:down (or navigation-uid uid) :end]))

      ;; going RIGHT at last index should always go to index 0 of block below
      (and right? end?) (when keyboard-navigation?
                          (.. e preventDefault)
                          (rf/dispatch [:down (or navigation-uid uid) 0]))

      ;; index 0 is special - always go to index 0 when going up or down
      ;; when caret is anywhere between start and end preserve the position and offset by char
      (and up? top-row?)      (when keyboard-navigation?
                                (.. e preventDefault)
                                (rf/dispatch [:up (or navigation-uid uid) char-offset]))
      (and down? bottom-row?) (when keyboard-navigation?
                                (.. e preventDefault)
                                (rf/dispatch [:down (or navigation-uid uid) char-offset])))))


;; Tab

(defn handle-tab
  "Bug: indenting sets the cursor position to 0, likely because a new textarea element is created on the DOM. Set selection appropriately.
  See :indent event for why value must be passed as well."
  [db e uid {:keys [read-value tab-handler navigation-uid] :as _state-hooks}]
  (.. e preventDefault)
  (let [{:keys [shift] :as d-key-down} (destruct-key-down e)
        selected-items                 (select-subs/items-value db)
        current-root-uid               (router/current-route-uid-value db)
        [uid embed-id]                 (db/uid-and-embed-id uid)
        local-string                   @read-value]
    (when (empty? selected-items)
      (if (fn? tab-handler)
        (tab-handler uid embed-id d-key-down)
        (if shift
          (rf/dispatch [:unindent {:uid              (or navigation-uid uid)
                                :editing-uid      uid
                                :d-key-down       d-key-down
                                :context-root-uid current-root-uid
                                :embed-id         embed-id
                                :local-string     local-string}])
          (rf/dispatch [:indent {:uid          (or navigation-uid uid)
                              :editing-uid  uid
                              :d-key-down   d-key-down
                              :local-string local-string}]))))))


(defn handle-escape
  "BUG: escape is fired 24 times for some reason."
  [db e uid {:keys [esc-handler] :as _state-hooks}]
  (.. e preventDefault)
  (if (fn? esc-handler)
    (esc-handler e uid)
    (if (inline-search.subs/type-value db uid)
      (rf/dispatch [::inline-search.events/close! uid])
      (rf/dispatch [:editing/uid nil]))))


(def throttled-dispatch-sync
  (throttle #(rf/dispatch-sync %) 50))


(defn handle-enter
  [db e uid {:keys [enter-handler navigation-uid cmd-enter-handler] :as state-hooks}]
  (let [{:keys [shift
                ctrl
                meta
                value
                start]
         :as   d-key-down} (destruct-key-down e)
        type               (inline-search.subs/type-value db uid)]
    (.. e preventDefault)
    (cond
      type                      (case type
                                  :slash    (auto-complete-slash db uid state-hooks e)
                                  :page     (auto-complete-inline db uid state-hooks e)
                                  :block    (auto-complete-inline db uid state-hooks e)
                                  :hashtag  (auto-complete-hashtag db uid state-hooks e)
                                  :template (auto-complete-template db uid state-hooks e)
                                  :property (auto-complete-property db uid state-hooks e))
      ;; shift-enter: add line break to textarea and move cursor to the next line.
      shift                     (replace-selection-with "\n")

      ;; A field with its own idea of what cmd-enter should mean (e.g. a
      ;; task's title toggling real status instead of text-prefix cycling
      ;; - see inline_task_title.cljs) gets first say, checked before the
      ;; generic prefix-cycling below. Without this, cmd-enter on a task's
      ;; title inserted a literal "{{[[TODO]]}} "/"{{[[DONE]]}} " prefix
      ;; straight into the title text - the exact "layering both"
      ;; markup-in-a-task-field bug the Tasks-unification plan exists to
      ;; eliminate, just reached through a different door (a keyboard
      ;; shortcut instead of a conversion action).
      (and (shortcut-key? meta ctrl) (fn? cmd-enter-handler))
      (cmd-enter-handler uid d-key-down)

      ;; cmd-enter: cycle todo states, then move cursor to the end of the line.
      ;; 13 is the length of the {{[[TODO]]}} and {{[[DONE]]}} string
      ;; this trick depends on the fact that they are of the same length.
      (shortcut-key? meta ctrl) (let [todo-prefix         "{{[[TODO]]}} "
                                      done-prefix         "{{[[DONE]]}} "
                                      no-prefix           ""
                                      first               (subs value 0 13)
                                      current-prefix      (cond (= first todo-prefix) todo-prefix
                                                                (= first done-prefix) done-prefix
                                                                :else                 no-prefix)
                                      new-prefix          (cond (= current-prefix no-prefix)   todo-prefix
                                                                (= current-prefix todo-prefix) done-prefix
                                                                (= current-prefix done-prefix) no-prefix)
                                      new-cursor-position (+ start (- (count current-prefix)) (count new-prefix))]
                                  (set-selection (.. e -target) 0 (count current-prefix))
                                  (replace-selection-with new-prefix)
                                  (set-cursor-position (.. e -target) new-cursor-position))
      ;; default: may mutate blocks, important action, no delay on 1st event, then throttled
      :else                     (if (fn? enter-handler)
                                  (enter-handler uid d-key-down)
                                  (throttled-dispatch-sync [:enter uid d-key-down navigation-uid])))))


;; Pair Chars: auto-balance for backspace and writing chars

(def PAIR-CHARS
  {"(" ")"
   "[" "]"
   "{" "}"
   "\"" "\""})


;; "`" "`"
;; "*" "*"
;; "_" "_"})


(defn surround
  "https://github.com/tpope/vim-surround"
  [selection around]
  (if-let [complement (get PAIR-CHARS around)]
    (str around selection complement)
    (str around selection around)))


(defn surround-and-set
  ;; Default to n=2 because it's more common.
  ([e surround-text]
   (surround-and-set e surround-text 2))
  ([e surround-text n]
   (let [{:keys [selection start end target]} (destruct-key-down e)
         selection?       (not= start end)]
     (.preventDefault e)
     (.stopPropagation e)
     (let [selection (surround selection surround-text)]

       (replace-selection-with selection)
       (if selection?
         (set-selection target (+ n start) (+ n end))
         (set-cursor-position target (+ start n)))))))


;; TODO: put text caret in correct position
(defn handle-shortcuts
  [db e uid {:keys [save-fn] :as _state-hooks}]
  (let [{:keys [key-code head tail selection target value shift alt]} (destruct-key-down e)]
    (cond
      (and (= key-code KeyCodes.A) (= selection value)) (let [closest-node-page  (.. target (closest ".node-page"))
                                                              closest-block-page (.. target (closest ".block-page"))
                                                              closest            (or closest-node-page closest-block-page)
                                                              block              (db/get-block [:block/uid (.getAttribute closest "data-uid")])
                                                              children           (->> (:block/children block)
                                                                                      (sort-by :block/order)
                                                                                      (mapv :block/uid))]
                                                          (rf/dispatch [::select-events/set-items children]))

      (= key-code KeyCodes.B) (surround-and-set e "**")

      (= key-code KeyCodes.I) (surround-and-set e "*" 1)

      (= key-code KeyCodes.Y) (surround-and-set e "~~")

      (= key-code KeyCodes.U) (surround-and-set e "--")

      (= key-code KeyCodes.H) (surround-and-set e "^^")

      ;; if alt is pressed, zoom out of current block page
      ;; if caret within [[brackets]] or #[[brackets]], navigate to that page
      ;; if caret on a #hashtag, navigate to that page
      ;; if caret within ((uid)), navigate to that uid
      ;; otherwise zoom into current block

      (= key-code KeyCodes.O) (let [[uid _]   (db/uid-and-embed-id uid)
                                    link      (str (replace-first head #"(?s)(.*)\[\[" "")
                                                   (replace-first tail #"(?s)\]\](.*)" ""))
                                    hashtag   (str (replace-first head #"(?s).*#" "")
                                                   (replace-first tail #"(?s)\s(.*)" ""))
                                    block-ref (str (replace-first head #"(?s)(.*)\(\(" "")
                                                   (replace-first tail #"(?s)\)\)(.*)" ""))]

                                (.. e preventDefault)

                                ;; save block before navigating away
                                (save-fn)

                                (cond
                                  alt
                                  (when-let [parent-uid (->> [:block/uid (router/current-route-uid-value db)]
                                                             (common-db/get-parent-eid @db/dsdb)
                                                             second)]
                                    (router/navigate-uid parent-uid e))


                                  (and (re-find #"(?s)\[\[" head)
                                       (re-find #"(?s)\]\]" tail)
                                       (nil? (re-find #"(?s)\[" link))
                                       (nil? (re-find #"(?s)\]" link)))
                                  (let [eid (db/e-by-av :node/title link)]
                                    (if eid
                                      (router/navigate-page link e)
                                      (let [block-uid (common.utils/gen-block-uid)]
                                        (.blur target)
                                        (rf/dispatch [:page/new {:title     link
                                                              :block-uid block-uid
                                                              :shift?    shift
                                                              :source    :kbd-ctrl-o}]))))

                                  ;; same logic as link
                                  (and (re-find #"(?s)#" head)
                                       (re-find #"(?s)\s" tail))
                                  (let [eid (db/e-by-av :node/title hashtag)]
                                    (if eid
                                      (router/navigate-page hashtag e)
                                      (let [block-uid (common.utils/gen-block-uid)]
                                        (.blur target)
                                        (rf/dispatch [:page/new {:title     link
                                                              :block-uid block-uid
                                                              :shift?    shift
                                                              :source    :kbd-ctrl-o}]))))

                                  (and (re-find #"(?s)\(\(" head)
                                       (re-find #"(?s)\)\)" tail)
                                       (nil? (re-find #"(?s)\(" block-ref))
                                       (nil? (re-find #"(?s)\)" block-ref))
                                       (db/e-by-av :block/uid block-ref))
                                  (router/navigate-uid block-ref e)

                                  :else (router/navigate-uid uid e))))))


(defn intercept-pair-char?
  "True only for the two pair-char cases that genuinely can't be left to
  native typing:
  - typing a close-char (or repeated \", which is its own close-char) that's
    already sitting right where the cursor is, which should skip over the
    existing one instead of inserting a duplicate;
  - typing any pair-char while a selection is active, which should wrap the
    selection instead of the browser's native behavior of deleting it.

  Opening a brand-new pair with the selection collapsed - the common case,
  e.g. typing the first or second \"[\" of \"[[\" - is deliberately NOT
  intercepted here. It's just a normal keystroke: native-typed like any
  other character, with the matching close-char inserted as a follow-up
  reaction in textarea-change (see auto-close-typed-pair! below) rather
  than a synchronous interception of the native insertion. See that
  function's docstring for why this split is what actually fixes the
  class of cursor/ordering bugs this code used to fight with
  requestAnimationFrame patches."
  [e]
  (let [{:keys [key start end value]} (destruct-key-down e)
        close-chars (-> PAIR-CHARS vals set)]
    (and (contains? (-> PAIR-CHARS seq flatten set) key)
         (or (not= start end)
             (and (contains? close-chars key)
                  (= key (nth value start nil)))))))


(defn double-pair-type
  "If the 4 characters centered on cursor position idx in value form an
  empty double-pair ([[]] or (())), the inline-search type it should open,
  else nil."
  [value idx]
  (when (and (>= idx 2) (<= (+ idx 2) (count value)))
    (case (subs value (- idx 2) (+ idx 2))
      "[[]]" :page
      "(())" :block
      nil)))


(defn double-pair-wrap-type
  "Same as double-pair-type, but for the wrap-selection case: the
  just-inserted open/close chars aren't adjacent, they're on either side of
  whatever was already selected, so the two pairs of chars are checked
  independently instead of as one contiguous window."
  [value start end]
  (when (and (>= start 1) (<= (+ end 3) (count value)))
    (case (str (subs value (dec start) (inc start))
               (subs value (+ end 1) (+ end 3)))
      "[[]]" :page
      "(())" :block
      nil)))


(defn handle-pair-char
  [e uid {:keys [update-fn]}]
  (let [{:keys [key target start end selection value]} (destruct-key-down e)]
    (.. e preventDefault)

    (cond
      ;; close char (or repeated ") already sitting at the cursor: skip over
      ;; it instead of writing a duplicate. No value change at all, so
      ;; there's no controlled-value re-render to race against - safe to
      ;; apply inline.
      (= selection "") (do (set-cursor-position target (inc start))
                           (rf/dispatch [::inline-search.events/close! uid]))

      ;; selection active: wrap it in the pair instead of letting native
      ;; typing delete it. The block's own textarea is uncontrolled (see
      ;; athens.types.default.view/outline-view-el's :uncontrolled? true -
      ;; update-fn only mirrors the value into a plain, non-reactive atom
      ;; for save/autosave, it does not touch the DOM), so the visible
      ;; value has to be written directly here first, same pattern as
      ;; replace-range! - not execCommand. r/after-render runs the
      ;; selection fix-up synchronously right after Reagent's next commit
      ;; (the same guarantee React's useLayoutEffect gives - not a
      ;; requestAnimationFrame guess at when paint happens), so there's no
      ;; window for anything else to land in between.
      (not= selection "") (let [surround-selection (surround selection key)
                                new-value (str (subs value 0 start) surround-selection (subs value end))]
                            (set! (.-value target) new-value)
                            (update-fn new-value)
                            (r/after-render #(set-selection target (inc start) (inc end)))
                            (when-let [type (double-pair-wrap-type new-value start end)]
                              (rf/dispatch [::inline-search.events/set-type! uid type])
                              (rf/dispatch [::inline-search.events/set-index! uid 0])
                              (rf/dispatch [::inline-search.events/set-results!
                                            uid
                                            ((case type :page db/search-in-node-title :block db/search-in-block-content)
                                             selection)])
                              (rf/dispatch [::inline-search.events/set-query! uid selection]))))))


(defn auto-close-typed-pair!
  "The follow-up half of intercept-pair-char?'s split: reacts to a plain,
  already-completed native keystroke that just typed an unmatched opening
  pair-char with the selection collapsed - e.g. either \"[\" of \"[[\" -
  and splices in the matching close-char right after the cursor, leaving
  the cursor exactly where native typing already put it.

  This is what actually fixes the cursor bugs the old execCommand +
  requestAnimationFrame code was chasing: the open-char itself is never
  intercepted, so it goes through the browser's completely ordinary native
  insertion (same as every other character - real undo/redo, real IME,
  real cursor placement, no controlled-input race possible because nothing
  about typing it is special). Only the close-char is state-driven, and
  its cursor placement is applied via r/after-render - synchronous with
  Reagent's own next commit, not a separate timer that can be outrun by
  the next keystroke.

  Scoped to genuine single-character typing via the DOM's own
  e.nativeEvent.inputType (\"insertText\"), so paste and other
  programmatic value changes never trigger this.

  The block's own textarea is uncontrolled (see
  athens.types.default.view/outline-view-el's :uncontrolled? true -
  update-fn only mirrors the value into a plain, non-reactive atom for
  save/autosave, it does not touch the DOM), so the close-char has to be
  written to target.value directly here, same pattern as replace-range!,
  or it silently never appears - no error, no exception, just a value
  that only ever changes in the bookkeeping atom nothing else reads."
  [e uid target value update-fn]
  (when (and (= "insertText" (.. e -nativeEvent -inputType))
             (= (.. target -selectionStart) (.. target -selectionEnd)))
    (let [pos   (.. target -selectionStart)
          typed (when (pos? pos) (subs value (dec pos) pos))
          close (get PAIR-CHARS typed)]
      (when close
        (let [new-value (str (subs value 0 pos) close (subs value pos))]
          (set! (.-value target) new-value)
          (update-fn new-value)
          (r/after-render #(set-selection target pos pos))
          (when-let [type (double-pair-type new-value pos)]
            (rf/dispatch [::inline-search.events/set-type! uid type])
            ;; Explicitly nil, not left alone, to avoid seemingly
            ;; nondeterministic behavior caused by a previous :search/index.
            (rf/dispatch [::inline-search.events/set-index! uid nil])
            (rf/dispatch [::inline-search.events/clear-results! uid])
            (rf/dispatch [::inline-search.events/clear-query! uid])))))))


;; Backspace

(defn handle-backspace
  [db e uid {:keys [backspace-handler] :as _state-hooks}]
  (let [{:keys [start value target end]} (destruct-key-down e)
        no-selection? (= start end)
        sub-str (subs value (dec start) (inc start))
        possible-pair (#{"[]" "{}" "()"} sub-str)
        head    (subs value 0 (dec start))
        type (inline-search.subs/type-value db uid)
        look-behind-char (nth value (dec start) nil)]

    (cond
      (and (block-start? e) no-selection?) (if (fn? backspace-handler)
                                             (do
                                               ;; A custom handler owns this
                                               ;; structural input transition;
                                               ;; the browser must not apply a
                                               ;; second native deletion after
                                               ;; it changes editor ownership.
                                               (.. e preventDefault)
                                               (backspace-handler uid value))
                                             (rf/dispatch [:backspace uid value]))
      ;; pair char: hide inline search and auto-balance
      possible-pair (do
                      (.. e preventDefault)
                      (rf/dispatch [::inline-search.events/close! uid])
                      (set-selection target (dec start) (inc start))
                      (replace-selection-with ""))

      ;; slash: close dropdown
      (and (= "/" look-behind-char) (= type :slash)) (rf/dispatch [::inline-search.events/close! uid])
      ;; hashtag: close dropdown
      (and (= "#" look-behind-char) (= type :hashtag)) (rf/dispatch [::inline-search.events/close! uid])
      ;; semicolon: close dropdown
      (and (= ";" look-behind-char) (= type :template)) (rf/dispatch [::inline-search.events/close! uid])
      ;; colon: close dropdown
      (and (= ":" look-behind-char) (= type :property)) (rf/dispatch [::inline-search.events/close! uid])
      ;; dropdown is open: update query
      type (update-query db uid head "" type))))


;; Character: for queries

(defn is-character-key?
  "Closure returns true even when using modifier keys. We do not make that assumption."
  [e]
  (let [{:keys [meta ctrl alt key-code]} (destruct-key-down e)]
    (and (not meta) (not ctrl) (not alt)
         (isCharacterKey key-code))))


(defn write-char
  "When user types /, trigger slash menu.
  If user writes a character while there is a slash/type, update query and results."
  [db e uid]
  (let [{:keys [head key value start]} (destruct-key-down e)
        type (inline-search.subs/type-value db uid)
        look-behind-char (nth value (dec start) nil)]
    (cond
      (and (= key " ") (= type :hashtag)) (do
                                            (rf/dispatch [::inline-search.events/close! uid])
                                            (rf/dispatch [::inline-search.events/clear-results! uid]))
      (and (= key "/") (nil? type)) (rf/dispatch-sync
                                      [::inline-search.events/set-state! uid
                                       {:type :slash :index 0 :results (slash-options db) :query ""}])
      (and (= key "#") (nil? type)) (do
                                      (rf/dispatch [::inline-search.events/set-type! uid :hashtag])
                                      (rf/dispatch [::inline-search.events/set-index! uid 0])
                                      (rf/dispatch [::inline-search.events/clear-results! uid])
                                      (rf/dispatch [::inline-search.events/clear-query! uid]))
      (and (= key ";" look-behind-char)
           (nil? type))             (do
                                      (rf/dispatch [::inline-search.events/set-type! uid :template])
                                      (rf/dispatch [::inline-search.events/set-index! uid 0])
                                      (rf/dispatch [::inline-search.events/clear-results! uid])
                                      (rf/dispatch [::inline-search.events/clear-query! uid]))
      (and (settings/feature-flag-enabled? db :properties)
           (= key ":" look-behind-char)
           (nil? type))             (do
                                      (rf/dispatch [::inline-search.events/set-type! uid :property])
                                      (rf/dispatch [::inline-search.events/set-index! uid 0])
                                      (rf/dispatch [::inline-search.events/clear-results! uid])
                                      (rf/dispatch [::inline-search.events/clear-query! uid]))

      type (update-query db uid head key type))))


(defn handle-delete
  "Delete has the same behavior as pressing backspace on the next block."
  [e uid {:keys [read-value read-old-value delete-handler]}]
  (let [{:keys [start end value] :as d-key-down} (destruct-key-down e)]
    (if (fn? delete-handler)
      (delete-handler uid d-key-down)
      (let [no-selection?             (= start end)
            end?                      (= end (count value))
            ;; using original block uid(o-uid) data to get next block
            [o-uid embed-id]          (db/uid-and-embed-id uid)
            next-block-uid            (db/next-block-uid o-uid)]
        (when (and no-selection? end? next-block-uid)
          (let [next-block (db/get-block [:block/uid (-> next-block-uid db/uid-and-embed-id first)])]
            (rf/dispatch [:backspace
                       (cond-> next-block-uid
                         embed-id (str "-embed-" embed-id))
                       (:block/string next-block)
                       (when-not (= @read-value @read-old-value)
                         @read-value)])))))))


(defn textarea-key-down
  [e uid {:as state-hooks} caret-position last-key-w-shift? last-event]
  ;; The focused DOM textarea is the sole owner of its native key event.
  ;; A second, asynchronously-maintained editing flag can legitimately lag
  ;; a React mount/unmount boundary and must not veto an event the browser
  ;; delivered to the active element. editor/block-editor synchronizes that
  ;; app state on focus for navigation and presence consumers.
  (when (identical? (.-target e) (.-activeElement js/document))
    (let [d-event (destruct-key-down e)
          {:keys [meta ctrl shift key-code]} d-event
          ;; A plain, one-off deref of the whole app-db value - not
          ;; rf/subscribe. This whole function (and everything it calls)
          ;; runs imperatively off a native DOM keydown event, never from
          ;; a Reagent render pass, so there is no reactive context for
          ;; subscribe to attach a disposable reaction to - calling it here
          ;; used to warn ("Subscribe was called outside of a reactive
          ;; context") and leak. db is threaded through as a plain value
          ;; instead; every handler below reads derived state from it via
          ;; the matching plain calculation-helper fn (e.g.
          ;; athens.subs/feature-flags-value) rather than subscribing
          ;; itself. See https://github.com/day8/re-frame/blob/master/docs/FAQs/UseASubscriptionInAnEventHandler.md.
          db     @rf-db/app-db]

      (reset! last-event e)
      (reset! last-key-w-shift? shift)

      ;; update caret position for search dropdowns and for up/down
      (when (nil? (inline-search.subs/type-value db uid))
        (let [caret-pos (get-caret-position (.. e -target))]
          (reset! caret-position caret-pos)))

      ;; dispatch center
      ;; only when nothing is selected or duplicate/events dispatched
      ;; after some ops(like delete) can cause errors
      (when (empty? (select-subs/items-value db))
        (cond
          (arrow-key-direction e)         (handle-arrow-key db e uid state-hooks caret-position)
          (intercept-pair-char? e)        (handle-pair-char e uid state-hooks)
          (= key-code KeyCodes.TAB)       (handle-tab db e uid state-hooks)
          (= key-code KeyCodes.ENTER)     (handle-enter db e uid state-hooks)
          (= key-code KeyCodes.BACKSPACE) (handle-backspace db e uid state-hooks)
          (= key-code KeyCodes.DELETE)    (handle-delete e uid state-hooks)
          (= key-code KeyCodes.ESC)       (handle-escape db e uid state-hooks)
          (shortcut-key? meta ctrl)       (handle-shortcuts db e uid state-hooks)
          (is-character-key? e)           (write-char db e uid))))))
