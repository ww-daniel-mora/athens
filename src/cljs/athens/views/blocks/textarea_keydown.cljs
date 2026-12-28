(ns athens.views.blocks.textarea-keydown
  (:require
    ["/components/Icons/Icons" :refer [TimeNowIcon PersonIcon CheckboxIcon CalendarNowIcon CalendarTomorrowIcon CalendarYesterdayIcon BlockEmbedIcon TemplateIcon HTMLEmbedIcon YoutubeIcon LinkIcon FilterIcon MicrophoneIcon CleanUpIcon SummarizeIcon]]
    [athens.common-db :as common-db]
    [athens.common.utils :as common.utils]
    [athens.db :as db]
    [athens.editing :as editing]
    [athens.editor-elements :as editor-elements]
    [athens.events.auth :as events.auth]
    [athens.events.inline-search :as inline-search.events]
    [athens.events.selection :as select-events]
    [athens.events.when-here :as when-here]
    [athens.features.dictation.core :as dictation]
    [athens.features.find.core :as find]
    [athens.features.graph.core :as graph]
    [athens.features.rewriting.core :as rewriting]
    [athens.features.shortcuts.core :as shortcuts]
    [athens.lib.dates.core   :as dates]
    [athens.lib.embeds.core    :as embeds]
    [athens.lib.links.core     :as links]
    [athens.router :as router]
    [athens.subs :as app-subs]
    [athens.subs.inline-search :as inline-search.subs]
    [athens.subs.selection :as select-subs]
    [athens.types.query.handlers :as query-handlers]
    [athens.types.user-types.creation]
    [athens.types.user-types.db :as types-db]
    [athens.types.user-types.handlers :as type-handlers]
    [athens.util :as util :refer [scroll-if-needed get-caret-position shortcut-key?]]
    [athens.views.blocks.internal-representation :as internal-representation]
    [athens.views.pages.settings :as settings]
    [clojure.string :refer [replace-first blank? ends-with? includes? lower-case]]
    [goog.dom :refer [getElement]]
    [goog.dom.selection :refer [setStart setEnd getText setCursorPosition getEndPoints]]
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

(def ^:private TRIGGERS
  "What is typed to open each menu."
  {:slash    "/"
   :hashtag  "#"
   :template ";;"
   :property "::"
   :page     "[["
   :block    "(("})


(defn- find-blocks!
  "Fills the open menu of `uid` with the blocks that have `query` in them, when they are
  found. It is empty until then, so that nobody picks what fits an older query."
  [uid query]
  (if (blank? query)
    (find/forget! ::menu)
    (find/blocks! ::menu {:text query}
                  {:limit    20
                   :on-found #(rf/dispatch [::inline-search.events/set-results! uid query %])})))


(defn- set-menu!
  "Synchronous and in one step: the next key reads this state, and it can arrive
  before a queued event runs. `start` is where the query begins in the text, right
  after the trigger."
  [uid type start index query results]
  (when (#{:block :template} type)
    (find-blocks! uid query))
  (rf/dispatch-sync [::inline-search.events/set-state! uid
                     {:type type :start start :index index :query query :results results}]))


(defn slash-options
  "The commands of the slash menu. Takes the app db and not a subscription: this
  runs in DOM event handlers, outside a render."
  [db]
  (cond->
    ;; /todo inserts the plain {{[[TODO]]}} checkbox markup (cmd-enter
    ;; cycles it). Structured tasks are an ordinary user type now
    ;; (ADR-0008), listed with the other types below.
    [["Todo"          CheckboxIcon "{{[[TODO]]}} " "cmd-enter" nil]]

    ;; A query block is a direct conversion - its config properties are
    ;; written at creation (see
    ;; athens.types.query.handlers/convert-block-to-query!), so there's
    ;; no tab-through creation mode to enter.
    (:queries (app-subs/feature-flags-value db))
    (conj ["Query" FilterIcon :create-query nil nil])

    true
    (into [["Current Time"  TimeNowIcon (fn [] (.. (js/Date.) (toLocaleTimeString [] (clj->js {"timeStyle" "short"})))) nil nil]
           ["Today"         CalendarNowIcon (fn [] (str (links/page-link (:title (dates/get-day 0))) " ")) nil nil]
           ["Tomorrow"      CalendarTomorrowIcon (fn [] (links/page-link (:title (dates/get-day -1)))) nil nil]
           ["Yesterday"     CalendarYesterdayIcon (fn [] (links/page-link (:title (dates/get-day 1)))) nil nil]
           ["YouTube Embed" YoutubeIcon "{{[[youtube]]: }}" nil 2]
           ["iframe Embed"  HTMLEmbedIcon "{{iframe: }}" nil 2]
           ["Block Embed"   BlockEmbedIcon "{{[[embed]]: (())}}" nil 4]
           ["Template"      TemplateIcon ";;" nil nil]
           ["Property"      TemplateIcon "::" nil nil]
           (let [username (events.auth/current-user-display-name db)]
             [(str "Me (" username ")") PersonIcon (fn [] (links/page-link username)) nil nil])
           ;; :upload-attachment is a sentinel, not a string/fn expansion
           ;; like every other entry - handled as a special case in
           ;; complete-slash!, since a file upload is inherently async
           ;; (opens a native file picker, then a network round-trip) and
           ;; can't produce a string synchronously the way every other
           ;; slash command does.
           ["Attachment" LinkIcon :upload-attachment nil nil]])

    (and (dictation/enabled? db) (nil? (dictation/stage db)))
    (conj ["Dictate" MicrophoneIcon :dictate nil nil])

    ;; The keyboard's way to the button on the dictation bar.
    (= :listening (dictation/stage db))
    (conj ["Finish dictating" MicrophoneIcon :finish-dictating nil nil])

    (rewriting/enabled? db)
    (into [["Clean up"  CleanUpIcon   :clean-up nil nil]
           ["Summarize" SummarizeIcon :summarize nil nil]])

    ;; User-defined types (ADR-0008): every type page is a slash command,
    ;; listed after the built-ins under its own section label (the 6th
    ;; element, read by autocomplete-slash's renderer).
    true
    (into (map (fn [title] [title TemplateIcon [:create-typed title] nil nil "Your types"]))
          (types-db/all-types))))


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
  (let [results (graph/pages-matching query)
        create  (if (and (seq query)
                         (not (some #(= query (:node/title %)) results)))
                  [{:text (str "Create property: " query)}]
                  [])]
    (into create results)))


(defn- search
  "The results that the menu of `type` shows for `query` at once. Blocks are found later."
  [db type query]
  (case type
    (:block :template) []
    (:page :hashtag)   (graph/pages-matching query)
    :property          (search-or-create-node-title query)
    :slash             (filter-slash-options db query)))


(defn- typed-query
  "What `text`, which ends at the caret, has after the trigger of `uid`'s open
  menu. Nil when no menu is open or its trigger is no longer there."
  [db uid text]
  (let [trigger (TRIGGERS (inline-search.subs/type-value db uid))
        start   (inline-search.subs/start-value db uid)]
    (when (and trigger
               (<= (count trigger) start (count text))
               (= trigger (subs text (- start (count trigger)) start)))
      (subs text start))))


(defn- show-again!
  "Shows the results of the open menu for the text as it is now."
  [uid target]
  (let [db    @rf-db/app-db
        type  (inline-search.subs/type-value db uid)
        query (when type (typed-query db uid (:head (destruct-target target))))]
    (when query
      (set-menu! uid type (inline-search.subs/start-value db uid) 0 query (search db type query)))))


(defn- open-menu!
  "Opens the menu of `type`, whose trigger ends at the caret in `target`."
  [db uid type target]
  (set-menu! uid type (:start (destruct-target target))
             ;; No link is highlighted before something is typed.
             (when-not (#{:page :block} type) 0)
             ""
             (if (= :slash type) (slash-options db) []))
  (when (and (= :slash type) (types-db/types-loading?))
    ;; They come while an event is handled, which another cannot interrupt.
    (types-db/when-types-here! (fn [] (js/setTimeout #(show-again! uid target) 0)))))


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
  [target idx]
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


(defn- complete-slash!
  [block-uid state-hooks target {:keys [from end value]} [caption _ expansion _ pos]]
  (cond
    ;; The trigger text goes at once. The file picker and the upload that follow
    ;; take their time.
    (= expansion :upload-attachment)
    (do
      (replace-range! state-hooks target value from end "" from)
      (open-attachment-picker! target from))

    (= expansion :dictate)
    (do
      (replace-range! state-hooks target value from end "" from)
      (dictation/start! block-uid (subs value 0 from)))

    (= expansion :finish-dictating)
    (do
      (replace-range! state-hooks target value from end "" from)
      (dictation/stop!))

    (#{:clean-up :summarize} expansion)
    (do
      (replace-range! state-hooks target value from end "" from)
      ((case expansion
         :clean-up  rewriting/clean-up!
         :summarize rewriting/summarize!) block-uid))

    (and (vector? expansion) (= :create-typed (first expansion)))
    (do
      ;; The next key belongs to the typed block's title, so its editor
      ;; replaces this one before returning. The new editor takes over
      ;; focus, caret and text (athens.types.default.view/resume-draft!).
      (replace-range! state-hooks target value from end "" from)
      (rf/dispatch-sync [:typed.creation/start! block-uid])
      (type-handlers/convert-block-to-type! block-uid (second expansion) @(:read-value state-hooks))
      (r/flush))

    (= expansion :create-query)
    (do
      (replace-range! state-hooks target value from end "" from)
      (query-handlers/convert-block-to-query! {:block/uid block-uid}))

    :else
    (let [expand (if (fn? expansion) (expansion) expansion)]
      (replace-range! state-hooks target value from end expand
                      (+ from (count expand) (- (or pos 0))))
      (when-let [menu (case caption
                        "Block Embed" :block
                        "Template"    :template
                        "Property"    :property
                        nil)]
        (open-menu! @rf-db/app-db block-uid menu target)))))


(defn- complete-hashtag!
  [state-hooks target {:keys [start end value]} {:keys [node/title block/uid]}]
  (when-let [expansion (or title uid)]
    (let [expand (links/page-link expansion)]
      (replace-range! state-hooks target value start end expand (+ start (count expand))))))


(defn- complete-link!
  "Puts the caret after the closing brackets, and adds them when they are missing:
  an on-screen keyboard that composes text gets no pair (see
  `auto-close-typed-pair!`). Without a result the text stays as typed."
  [state-hooks target {:keys [start end value]} close {:keys [node/title block/uid]}]
  (let [closed? (= close (subs value end (+ end (count close))))]
    (if-let [expansion (or title uid)]
      (replace-range! state-hooks target value start end
                      (cond-> expansion (not closed?) (str close))
                      (+ start (count expansion) (count close)))
      (set-cursor-position target (cond-> end closed? (+ (count close)))))))


(defn- complete-template!
  "Puts the blocks of a template in the place of what was typed to find it. They can come
  later. What was typed since then stays, and an editor that left the block, or in which
  that text is another now, gets none."
  [block-uid {:keys [read-value] :as state-hooks} target {:keys [from end value]} {:keys [block/uid]}]
  (when uid
    (let [at-once? (volatile! true)]
      (when-here/do! [[:tree uid]]
                     (fn []
                       (let [now       (.-value target)
                             in-place? (or @at-once?
                                           (and (identical? target (.-activeElement js/document))
                                                (= (subs value 0 end) (subs now 0 end))))
                             source-ir (:block/children (common-db/get-internal-representation @db/dsdb [:block/uid uid]))]
                         (when (and source-ir in-place?)
                           (let [target-ir (->> source-ir
                                                internal-representation/new-uids-map
                                                (internal-representation/update-uids source-ir)
                                                (into []))
                                 caret     (if @at-once? from (max from (- (.-selectionStart target) (- end from))))]
                             (replace-range! state-hooks target (if @at-once? value now) from end "" caret)
                             (rf/dispatch [:paste-internal block-uid @read-value target-ir]))))))
      (vreset! at-once? false))))


(defn- complete-property!
  [block-uid {:keys [read-value] :as state-hooks} target {:keys [from end value query]} {:keys [block/uid]}]
  (let [parent-uid (:block/uid (peek (graph/path block-uid)))
        title      (or (graph/page-title uid) query)]
    (when (and (seq title) parent-uid)
      (replace-range! state-hooks target value from end "" from)
      (rf/dispatch [:block/move {:source-uid   block-uid
                                 :target-uid   parent-uid
                                 :target-rel   {:page/title title}
                                 :local-string @read-value}]))))


(defn complete!
  "Closes the open menu of `uid` and puts `result` where its trigger and query are.
  `result` is one of the menu's results, or nil when it has none. Only closes when
  the trigger is no longer in the text."
  [uid state-hooks target result]
  (let [db    @rf-db/app-db
        type  (inline-search.subs/type-value db uid)
        start (inline-search.subs/start-value db uid)
        {:keys [end value]} (destruct-target target)
        query (typed-query db uid (subs value 0 end))
        ;; `from` is where the trigger begins, `start` where the query does.
        text  {:from  (- start (count (TRIGGERS type)))
               :start start
               :end   end
               :value value
               :query query}]
    (rf/dispatch-sync [::inline-search.events/close! uid])
    (when query
      (case type
        :slash    (complete-slash! uid state-hooks target text result)
        :hashtag  (complete-hashtag! state-hooks target text result)
        :page     (complete-link! state-hooks target text "]]" result)
        :block    (complete-link! state-hooks target text "))" result)
        :template (complete-template! uid state-hooks target text result)
        :property (complete-property! uid state-hooks target text result)))))


(defn pick!
  "Completes the open menu of `uid` with the `result` that was clicked, and puts
  the caret back in the editor.

  The editor can be another element than when the menu was drawn, so this asks for
  the one that is mounted now."
  [uid state-hooks result]
  (when-let [target (editor-elements/editor uid)]
    (.focus target)
    (complete! uid state-hooks target result)))


;; Keys from the editing bar


(defn press-key!
  "Delivers a key to the editor in `textarea` as a keyboard would, so that a
  button and its shortcut are one implementation. Returns false when the editor
  handled the key, so that what a browser does by itself must not follow."
  [textarea key key-code shift?]
  (.dispatchEvent textarea (js/KeyboardEvent. "keydown" #js {:key        key
                                                             :keyCode    key-code
                                                             :shiftKey   shift?
                                                             :bubbles    true
                                                             :cancelable true})))


(defn type-char!
  "Types one character into the focused `textarea`: the keydown, then the
  insertion, which pairs brackets and opens the menus."
  [textarea char key-code]
  (when (press-key! textarea char key-code false)
    (replace-selection-with char)
    ;; The pairing places the caret after a render, and the next character
    ;; has to land there.
    (r/flush)))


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


(defn- caret-row
  "Whether the caret, at `top` in `textarea` with rows of `height`, is on the
  first and on the last row of text. The padding around the text is no row."
  [textarea {:keys [top height]}]
  (let [style       (js/getComputedStyle textarea)
        padding-top (js/parseFloat (.-paddingTop style))
        text-height (- (.-offsetHeight textarea) padding-top (js/parseFloat (.-paddingBottom style)))
        row         (js/Math.floor (/ (- top padding-top) height))]
    {:first-row? (<= row 0)
     :last-row?  (>= row (dec (js/Math.round (/ text-height height))))}))


(defn handle-arrow-key
  [db e uid {:keys [keyboard-navigation?]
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
        {:keys [first-row? last-row?]} (caret-row target @caret-position)
        up?                  (= key-code KeyCodes.UP)
        down?                (= key-code KeyCodes.DOWN)
        left?                (= key-code KeyCodes.LEFT)
        right?               (= key-code KeyCodes.RIGHT)
        shortcut             (shortcuts/pressed (destruct-key-down e))
        [char-offset _]      (get-end-points target)]

    (cond
      ;; Shift: select block if leaving block content boundaries (top or bottom rows). Otherwise select textarea text (default)
      shift (cond
              left?                        nil
              right?                       nil
              (or (and (= :select-previous shortcut) first-row?)
                  (and (= :select-next shortcut) last-row?))
              (do
                (.. target blur)
                (rf/dispatch [::select-events/add-item uid (if (= :select-previous shortcut) :first :last)])))

      ;; Control (Command on mac): fold or unfold blocks
      (shortcut-key? meta ctrl)
      (cond
        left?          nil
        right?         nil
        (#{:fold :unfold} shortcut)
        (do
          (.. e preventDefault)
          (rf/dispatch [:block/open {:block-uid (embeds/own-uid uid)
                                     :open?     (= :unfold shortcut)}])))

      ;; Type, one of #{:slash :block :page}: If slash commands or inline search is open, cycle through options
      type (cond
             (or left? right?) (do
                                 (rf/dispatch-sync [::inline-search.events/close! uid])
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
                            (rf/dispatch [:up uid :end]))

      (and down? end?) (when keyboard-navigation?
                         (.. e preventDefault)
                         (rf/dispatch [:down uid :end]))

      ;; going RIGHT at last index should always go to index 0 of block below
      (and right? end?) (when keyboard-navigation?
                          (.. e preventDefault)
                          (rf/dispatch [:down uid 0]))

      ;; index 0 is special - always go to index 0 when going up or down
      ;; when caret is anywhere between start and end preserve the position and offset by char
      (and up? first-row?)      (when keyboard-navigation?
                                  (.. e preventDefault)
                                  (rf/dispatch [:up uid char-offset]))
      (and down? last-row?) (when keyboard-navigation?
                              (.. e preventDefault)
                              (rf/dispatch [:down uid char-offset])))))


;; Tab

(defn handle-tab
  "Moves the block in one level, or out with Shift, and keeps the selection. A
  `tab-handler` takes the key instead."
  [db e uid {:keys [read-value tab-handler] :as _state-hooks}]
  (.. e preventDefault)
  (let [d-key-down       (destruct-key-down e)
        selected-items   (select-subs/items-value db)
        current-root-uid (router/current-route-uid-value db)]
    (when (empty? selected-items)
      (if (fn? tab-handler)
        (tab-handler d-key-down)
        ((if (= :unindent (shortcuts/pressed d-key-down)) editing/unindent! editing/indent!)
         {:uid              uid
          :element          (:target d-key-down)
          :context-root-uid current-root-uid
          :string           @read-value})))))


(defn handle-escape
  "BUG: escape is fired 24 times for some reason."
  [db e uid {:keys [esc-handler] :as _state-hooks}]
  (.. e preventDefault)
  (if (fn? esc-handler)
    (esc-handler e uid)
    (if (inline-search.subs/type-value db uid)
      (rf/dispatch-sync [::inline-search.events/close! uid])
      (rf/dispatch [:editing/uid nil]))))


(defn handle-enter
  [db e uid {:keys [enter-handler cmd-enter-handler] :as state-hooks}]
  (let [{:keys [shift
                value
                start
                target]
         :as   d-key-down} (destruct-key-down e)
        checkbox?          (= :checkbox (shortcuts/pressed d-key-down))
        type               (inline-search.subs/type-value db uid)]
    (.. e preventDefault)
    (cond
      type                      (complete! uid state-hooks target
                                           (nth (inline-search.subs/results-value db uid)
                                                (or (inline-search.subs/index-value db uid) 0)
                                                nil))
      ;; shift-enter: add line break to textarea and move cursor to the next line.
      shift                     (replace-selection-with "\n")

      ;; A field with its own idea of what cmd-enter should mean (a typed
      ;; block toggling its checkbox, see athens.types.user-types.view)
      ;; gets first say, before the generic prefix-cycling below - which
      ;; would otherwise insert a literal "{{[[TODO]]}} " prefix into a
      ;; typed block's title, layering two checkboxes.
      (and checkbox? (fn? cmd-enter-handler))
      (cmd-enter-handler uid d-key-down)

      ;; cmd-enter: cycle todo states, then move cursor to the end of the line.
      ;; 13 is the length of the {{[[TODO]]}} and {{[[DONE]]}} string
      ;; this trick depends on the fact that they are of the same length.
      checkbox?                 (let [todo-prefix         "{{[[TODO]]}} "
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
      :else                     (if (fn? enter-handler)
                                  (enter-handler uid d-key-down)
                                  (editing/enter! uid d-key-down)))))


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


(def ^:private OPENS
  "The shortcuts that open what is at the caret, or zoom."
  #{:open-link :zoom-out})


;; TODO: put text caret in correct position
(defn handle-shortcuts
  [db e uid {:keys [save-fn] :as _state-hooks}]
  (let [{:keys [head tail selection target value shift]
         :as   d-key-down} (destruct-key-down e)
        pressed            (shortcuts/pressed d-key-down)]
    (cond
      (and (= :select-all pressed) (= selection value)) (let [closest-node-page  (.. target (closest ".node-page"))
                                                              closest-block-page (.. target (closest ".block-page"))
                                                              closest            (or closest-node-page closest-block-page)
                                                              block              (graph/block (.getAttribute closest "data-uid"))
                                                              children           (mapv :block/uid (:block/children block))]
                                                          (rf/dispatch [::select-events/set-items children]))

      (= :bold pressed) (surround-and-set e "**")

      (= :italic pressed) (surround-and-set e "*" 1)

      (= :strikethrough pressed) (surround-and-set e "~~")

      (= :underline pressed) (surround-and-set e "--")

      (= :highlight pressed) (surround-and-set e "^^")

      ;; if alt is pressed, zoom out of current block page
      ;; if caret within [[brackets]] or #[[brackets]], navigate to that page
      ;; if caret on a #hashtag, navigate to that page
      ;; if caret within ((uid)), navigate to that uid
      ;; otherwise zoom into current block

      (OPENS pressed)         (let [uid       (embeds/own-uid uid)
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
                                  (= :zoom-out pressed)
                                  (when-let [parent-uid (:block/uid (peek (graph/path (router/current-route-uid-value db))))]
                                    (router/navigate-uid parent-uid e))


                                  (and (re-find #"(?s)\[\[" head)
                                       (re-find #"(?s)\]\]" tail)
                                       (nil? (re-find #"(?s)\[" link))
                                       (nil? (re-find #"(?s)\]" link)))
                                  (if (graph/page-uid link)
                                    (router/navigate-page link e)
                                    (let [block-uid (common.utils/gen-block-uid)]
                                      (.blur target)
                                      (rf/dispatch [:page/new {:title     link
                                                               :block-uid block-uid
                                                               :shift?    shift
                                                               :source    :kbd-ctrl-o}])))

                                  ;; same logic as link
                                  (and (re-find #"(?s)#" head)
                                       (re-find #"(?s)\s" tail))
                                  (if (graph/page-uid hashtag)
                                    (router/navigate-page hashtag e)
                                    (let [block-uid (common.utils/gen-block-uid)]
                                      (.blur target)
                                      (rf/dispatch [:page/new {:title     hashtag
                                                               :block-uid block-uid
                                                               :shift?    shift
                                                               :source    :kbd-ctrl-o}])))

                                  (and (re-find #"(?s)\(\(" head)
                                       (re-find #"(?s)\)\)" tail)
                                       (nil? (re-find #"(?s)\(" block-ref))
                                       (nil? (re-find #"(?s)\)" block-ref))
                                       (graph/in-graph? block-ref))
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

  An opening char with nothing selected is left to the browser, and
  auto-close-typed-pair! adds its other half afterwards: a character that the
  browser inserts keeps the caret and the next key in order."
  [e]
  (let [{:keys [key start end value]} (destruct-key-down e)
        close-chars (-> PAIR-CHARS vals set)]
    (and (contains? (-> PAIR-CHARS seq flatten set) key)
         (or (not= start end)
             (and (contains? close-chars key)
                  (= key (nth value start nil)))))))


;; "[[]]" -> :page, "(())" -> :block.
(def ^:private DOUBLE-PAIRS
  (into {}
        (for [type [:page :block]
              :let [trigger (TRIGGERS type)]]
          [(apply str trigger (map (comp PAIR-CHARS str) trigger)) type])))


(defn- double-pair-type
  "If the 4 characters centered on cursor position idx in value form an
  empty double-pair ([[]] or (())), the inline-search type it should open,
  else nil."
  [value idx]
  (when (and (>= idx 2) (<= (+ idx 2) (count value)))
    (DOUBLE-PAIRS (subs value (- idx 2) (+ idx 2)))))


(defn- double-pair-wrap-type
  "Same as double-pair-type, but for the wrap-selection case: the
  just-inserted open/close chars aren't adjacent, they're on either side of
  whatever was already selected, so the two pairs of chars are checked
  independently instead of as one contiguous window."
  [value start end]
  (when (and (>= start 1) (<= (+ end 3) (count value)))
    (DOUBLE-PAIRS (str (subs value (dec start) (inc start))
                       (subs value (+ end 1) (+ end 3))))))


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
                           (rf/dispatch-sync [::inline-search.events/close! uid]))

      ;; selection active: wrap it in the pair instead of letting native
      ;; typing delete it. Block editors are uncontrolled, so the value is
      ;; written to the DOM here, and the selection restored at once.
      (not= selection "") (let [surround-selection (surround selection key)
                                new-value (str (subs value 0 start) surround-selection (subs value end))]
                            (set! (.-value target) new-value)
                            (update-fn new-value)
                            (set-selection target (inc start) (inc end))
                            (when-let [type (double-pair-wrap-type new-value start end)]
                              (set-menu! uid type (inc start) 0 selection
                                         (search @rf-db/app-db type selection)))))))


(defn- auto-close-typed-pair!
  "Reacts to an already-inserted, typed opening pair-char with a collapsed
  selection - e.g. either \"[\" of \"[[\" - by splicing in the close-char after
  the caret. The keystroke itself is native (see intercept-pair-char?).

  A close-char typed in front of the same one takes its place. A keyboard that
  names its keys never gets here with one: intercept-pair-char? took the key.

  Only for typing (inputType \"insertText\"), never paste. Nor while the keyboard
  composes: writing .value would end that and could double the text.

  The caret is put back before this returns: writing .value moves it to the
  end, and the next key can arrive before any later frame."
  [e target update-fn]
  (let [{:keys [start end head tail]} (destruct-target target)]
    (when (and (= "insertText" (.. e -nativeEvent -inputType))
               (pos? start)
               (= start end))
      (let [typed    (subs head (dec start))
            closes?  (contains? (set (vals PAIR-CHARS)) typed)
            new-tail (cond
                       (and closes? (= typed (subs tail 0 1))) (subs tail 1)
                       (get PAIR-CHARS typed)                  (str (get PAIR-CHARS typed) tail))]
        (when new-tail
          (let [new-value (str head new-tail)]
            (set! (.-value target) new-value)
            (update-fn new-value)
            (set-selection target start start)))))))


(defn- menu-opened-by
  "The type of menu that the character just typed before the caret opens, or nil.
  An opening pair does so also inside another menu's query. It has its closing
  half by now, except from a keyboard that composes text."
  [db uid input-type {:keys [value head start]}]
  (let [typed? #(ends-with? head (TRIGGERS %))]
    (case input-type
      ("insertText" "insertCompositionText")
      (or (if (= "insertText" input-type)
            (double-pair-type value start)
            (some #(when (typed? %) %) [:page :block]))
          (when-not (inline-search.subs/type-value db uid)
            (cond
              (typed? :slash)    :slash
              (typed? :hashtag)  :hashtag
              (typed? :template) :template
              (and (typed? :property)
                   (settings/feature-flag-enabled? db :properties)) :property)))
      nil)))


(defn- follow-typing!
  "Opens, filters and closes the menus by what the text says after a change. Not
  by the key: on-screen keyboards do not name theirs."
  [e uid target]
  (let [db         @rf-db/app-db
        input-type (.. e -nativeEvent -inputType)
        data       (or (.. e -nativeEvent -data) "")
        {:keys [head start end] :as text} (destruct-target target)
        type       (inline-search.subs/type-value db uid)
        opens      (when (and (= start end)
                              (seq data)
                              (ends-with? head (last data)))
                     (menu-opened-by db uid input-type text))]
    (cond
      opens (open-menu! db uid opens target)
      type  (let [query   (typed-query db uid head)
                  results (when query (search db type query))]
              (if (or (nil? query)
                      (case type
                        :hashtag (includes? query " ")
                        :page    (includes? query "]")
                        :block   (includes? query ")")
                        ;; Not while the types of the person are on their way.
                        :slash   (and (empty? results) (not (types-db/types-loading?)))
                        false))
                (rf/dispatch-sync [::inline-search.events/close! uid])
                (set-menu! uid type (inline-search.subs/start-value db uid) 0 query results))))))


(def ^:private EMPTY-PAIRS #{"[]" "{}" "()"})


(defn- delete-rest-of-pair!
  "Deletes the closing bracket after Backspace has deleted the opening one right
  in front of it. `before` is the text from before. For a keyboard that does not
  name its keys: handle-backspace does the same for the others."
  [e target update-fn before]
  (let [{:keys [start head tail]} (destruct-target target)
        pair (subs (str before) start (+ start 2))]
    (when (and (= "deleteContentBackward" (.. e -nativeEvent -inputType))
               (EMPTY-PAIRS pair)
               (= before (str head (first pair) tail)))
      (let [new-value (str head (subs tail 1))]
        (set! (.-value target) new-value)
        (update-fn new-value)
        (set-cursor-position target start)))))


(defn typed!
  "After each change of the text in `target`, which was `before`: closes a pair of
  brackets or deletes the rest of one, and keeps the menus in step."
  [e uid target update-fn before]
  (auto-close-typed-pair! e target update-fn)
  (delete-rest-of-pair! e target update-fn before)
  (follow-typing! e uid target))


;; Backspace

(defn handle-backspace
  [e uid {:keys [backspace-handler] :as _state-hooks}]
  (let [{:keys [start value target end]} (destruct-key-down e)
        no-selection? (= start end)
        sub-str (subs value (dec start) (inc start))
        possible-pair (EMPTY-PAIRS sub-str)]

    (cond
      ;; The browser deletes in the editor that has the focus when this returns,
      ;; which can be another one by then.
      (and (block-start? e) no-selection?) (do
                                             (.. e preventDefault)
                                             (if (fn? backspace-handler)
                                               (backspace-handler uid value)
                                               (editing/backspace! uid value target)))
      ;; pair char: hide inline search and auto-balance
      possible-pair (do
                      (.. e preventDefault)
                      (rf/dispatch-sync [::inline-search.events/close! uid])
                      (set-selection target (dec start) (inc start))
                      (replace-selection-with "")))))


(defn handle-delete
  "At the end of a block, does what Backspace does at the start of the next."
  [e uid {:keys [read-value delete-handler]}]
  (let [{:keys [start end value] :as d-key-down} (destruct-key-down e)]
    (if (fn? delete-handler)
      (delete-handler uid d-key-down)
      (let [no-selection?             (= start end)
            end?                      (= end (count value))
            ;; using original block uid(o-uid) data to get next block
            o-uid                     (embeds/own-uid uid)
            embed-id                  (embeds/embed-of uid)
            next-block-uid            (db/next-block-uid o-uid)]
        (when (and no-selection? end? next-block-uid)
          (let [next-block (graph/heading (embeds/own-uid next-block-uid))]
            (.. e preventDefault)
            (editing/backspace! (embeds/inside next-block-uid embed-id)
                                (:block/string next-block)
                                (:target d-key-down)
                                [uid @read-value])))))))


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
          (= key-code KeyCodes.BACKSPACE) (handle-backspace e uid state-hooks)
          (= key-code KeyCodes.DELETE)    (handle-delete e uid state-hooks)
          (= key-code KeyCodes.ESC)       (handle-escape db e uid state-hooks)
          (shortcut-key? meta ctrl)       (handle-shortcuts db e uid state-hooks))))))
