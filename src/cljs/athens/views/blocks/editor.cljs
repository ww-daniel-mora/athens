(ns athens.views.blocks.editor
  (:require
    ["/components/Block/Content"                 :refer [Content]]
    [athens.autosize                             :as autosize]
    [athens.common.logging                       :as log]
    [athens.config                               :as config]
    [athens.db                                   :as db]
    [athens.events.selection                     :as select-events]
    [athens.parse-renderer                       :refer [parse-and-render]]
    [athens.subs                                 :as subs]
    [athens.subs.inline-search                   :as inline-search.subs]
    [athens.subs.selection                       :as select-subs]
    [athens.util                                 :as util]
    [athens.utils.markdown                       :as markdown]
    [athens.views.blocks.autocomplete-search     :as autocomplete-search]
    [athens.views.blocks.autocomplete-slash      :as autocomplete-slash]
    [athens.views.blocks.internal-representation :as internal-representation]
    [athens.views.blocks.textarea-keydown        :as textarea-keydown]
    [clojure.edn                                 :as edn]
    [clojure.set                                 :as set]
    [clojure.string                              :as str]
    [goog.events                                 :as goog-events]
    [re-frame.core                               :as rf]
    [re-frame.db                                 :as rf-db]
    [reagent.core                                :as r])
  (:import
    (goog.events
      EventType)))


(defn enter-handler-new-line
  [_uid _d-key-down]
  (textarea-keydown/replace-selection-with "\n"))


(defn find-selected-items
  "Used by both shift-click and click-drag for multi-block-selection.
  Given a mouse event, a source block, and a target block, highlight blocks.
  Find all blocks on the page using the DOM.
  Determine if direction is up or down.
  Algorithm: call select-up or select-down until start and end of vector are source and target.

  Bug: there isn't an algorithmic path for all pairs of source and target blocks, because sometimes the parent is
  highlighted, meaning a child block might not be selected itself. Rather, it inherits selection from parent.

  e.g.: 1 and 3 as source and target, or vice versa.
  • 1
  • 2
   • 3
  Because of this bug, add additional exit cases to prevent stack overflow.

  app-db is threaded in from the caller's own deref (textarea-click /
  textarea-mouse-enter below) rather than subscribed here directly -
  neither of those is a Reagent render pass, so rf/subscribe has no
  reaction to attach to there - see the fuller writeup on
  athens.views.blocks.textarea-keydown/textarea-key-down, fixed the same
  way first."
  [app-db e source-uid target-uid]
  (let [target              (.. e -target)
        page                (or (.. target (closest ".node-page"))
                                (.. target (closest ".block-page")))
        blocks              (some-> page
                                    (.. (querySelectorAll ".block-container"))
                                    array-seq
                                    vec)
        uids                (map util/get-dataset-uid blocks)
        uids->children-uids (->> (zipmap uids
                                         (map util/get-dataset-children-uids blocks))
                                 (remove #(-> % second empty?))
                                 (into {}))
        indexed-uids        (map-indexed vector uids)
        start-index         (->> indexed-uids
                                 (filter (fn [[_idx uid]]
                                           (= source-uid uid)))
                                 ffirst)
        end-index           (->> indexed-uids
                                 (filter (fn [[_idx uid]]
                                           (= target-uid uid)))
                                 ffirst)
        selected-uids       (set (select-subs/items-value app-db))
        candidate-uids      (->> indexed-uids
                                 (filter (fn [[idx _uid]]
                                           (<= (min start-index end-index)
                                               idx
                                               (max start-index end-index))))
                                 (map second)
                                 (into #{}))
        descendants-uids    (loop [descendants    #{}
                                   ancestors-uids candidate-uids]
                              (if (seq ancestors-uids)
                                (let [ancestors-children (->> ancestors-uids
                                                              (mapcat #(get uids->children-uids %))
                                                              (into #{}))]
                                  (recur (set/union descendants ancestors-children)
                                         ancestors-children))
                                descendants))
        to-remove-uids      (set/intersection selected-uids descendants-uids)
        selection-new-uids  (set/difference candidate-uids descendants-uids)
        new-selected-uids   (-> selected-uids
                                (set/difference to-remove-uids)
                                (set/union selection-new-uids))
        selection-order     (->> indexed-uids
                                 (filter (fn [[_k v]]
                                           (contains? new-selected-uids v)))
                                 (mapv second))]
    (when config/debug?
      (log/debug (str "selection: " (pr-str selected-uids)
                      ", candidates: " (pr-str candidate-uids)
                      ", descendants: " (pr-str descendants-uids)
                      ", rm: " (pr-str to-remove-uids)
                      ", add: " (pr-str selection-new-uids)))
      (log/debug :find-selected-items (pr-str {:source-uid      source-uid
                                               :target-uid      target-uid
                                               :selection-order selection-order})))
    (when (and start-index end-index)
      (rf/dispatch [::select-events/set-items selection-order]))))


;; Event Handlers

(defn textarea-paste
  "Clipboard data can only be accessed if user triggers JavaScript paste event.
  Uses previous keydown event to determine if shift was held, since the paste event has no knowledge of shift key.

  Image Cases:
  - items N=1, image/png
  - items N=2, text/html and image/png
  For both of these, just write image to filesystem. Roam behavior is to copy the <img> src and alt of the copied picture.
  Roam's approach is useful to preserve the original source url and description, but is unsafe in case the link breaks.
  Writing to filesystem (or to Firebase a la Roam) is useful, but has storage costs.
  Writing to filesystem each time for now until get feedback otherwise that user doesn't want to save the image.
  Can eventually become a setting.

  Plaintext cases:
  - User pastes and last keydown has shift -> default
  - User pastes and clipboard data doesn't have new lines -> default
  - User pastes without shift and clipboard data has new line characters -> PREVENT default and convert to outliner blocks"
  [e uid {:keys [update-fn read-value default-verbatim-paste?]
          :or   {default-verbatim-paste? false}
          :as   _state-hooks} last-key-w-shift?]
  (let [data                    (.. e -clipboardData)
        md-data                 (-> data
                                    (.getData "text/html")
                                    (markdown/html->md))
        text-data               (.getData data "text/plain")

        ;; With internal representation
        internal-representation (some-> (.getData data "application/athens-representation")
                                        edn/read-string)
        internal?               (seq internal-representation)
        new-uids                (internal-representation/new-uids-map internal-representation)
        repr-with-new-uids      (into [] (internal-representation/update-uids internal-representation new-uids))

        ;; For images in clipboard
        items               (array-seq (.. e -clipboardData -items))
        {:keys [head tail]} (athens.views.blocks.textarea-keydown/destruct-target (.-target e))
        img-regex           #"(?i)^image/(p?jpeg|gif|png)$"
        ;; Called from :paste-image/success (events.cljs), itself only
        ;; reached once the :http fx's upload has actually resolved (the
        ;; asset hash is already in hand) - update-fn's write is already
        ;; correctly sequenced after the real async work, so no additional
        ;; delay does anything here; a setTimeout used to wrap this for no
        ;; observable reason.
        callback            (fn [new-str]
                              (update-fn new-str))

        ;; External to internal representation
        text-to-inter (cond
                        (not (str/blank? md-data))
                        (internal-representation/text-to-internal-representation md-data)
                        (not (str/blank? text-data))
                        (internal-representation/text-to-internal-representation text-data))
        line-breaks   (re-find #"\r?\n" text-data)
        no-shift      (not @last-key-w-shift?)
        local-value   @read-value]


    (cond
      ;; For internal representation
      internal?
      (do
        (.. e preventDefault)
        (if default-verbatim-paste?
          (textarea-keydown/replace-selection-with text-data)
          (rf/dispatch [:paste-internal uid local-value repr-with-new-uids])))

      ;; For images
      (seq (filter (fn [item]
                     (let [datatype (.. item -type)]
                       (re-find img-regex datatype))) items))
      ;; Need dispatch-sync because with dispatch we lose the clipboard data context
      ;; on callee side
      (rf/dispatch-sync [:paste-image items head tail callback])

      ;; For external copy-paste
      (and line-breaks no-shift)
      (do
        (.. e preventDefault)
        (if default-verbatim-paste?
          (textarea-keydown/replace-selection-with text-data)
          (rf/dispatch [:paste-internal uid local-value text-to-inter])))

      (not no-shift)
      (do
        (.. e preventDefault)
        (rf/dispatch [:paste-verbatim uid text-data]))

      :else
      nil)))


(defn textarea-change
  [e uid {:keys [idle-fn update-fn]}]
  (let [target (.. e -target)
        value  (.. target -value)
        pos    (.. target -selectionStart)
        end    (.. target -selectionEnd)]
    (update-fn value)
    (idle-fn)
    ;; Confirmed directly (instrumenting HTMLTextAreaElement.prototype's own
    ;; "value" setter before the app boots, so React's internal value
    ;; tracker - which caches a direct reference to it per node - couldn't
    ;; evade the patch): on EVERY keystroke, React's own controlled-input
    ;; reconciliation (restoreStateOfTarget, then commitUpdate) writes
    ;; target.value twice before yielding back to this handler's caller -
    ;; once reverting to the pre-keystroke string, once committing the
    ;; final one - regardless of whether the string actually changed.
    ;; Assigning .value always resets selectionStart/End to the end of the
    ;; string, even to an identical string (native browser behavior, not
    ;; Athens' own doing). This is a real, general React 18+
    ;; controlled-textarea limitation - the same one React-bound rich text
    ;; editors like CodeMirror/Slate work around the same way: capture the
    ;; selection the moment native editing has already placed it correctly
    ;; (right here, before React's reconciliation has a chance to run for
    ;; this same event), and declare it to be re-applied via
    ;; r/after-render - synchronous with Reagent's own next commit, the
    ;; same guarantee useLayoutEffect gives - once React's own write has
    ;; already happened and settled. It's invisible for the overwhelmingly
    ;; common case of typing at the end of a block (end-of-string already
    ;; is the reset position), which is why this went unnoticed even
    ;; though it breaks any keystroke that isn't at the very end - page
    ;; name completion inside "[[", the search dropdown, and any ordinary
    ;; mid-block edit alike.
    (r/after-render
      (fn []
        (when (= (.. target -value) value)
          (set! (.-selectionStart target) pos)
          (set! (.-selectionEnd target) end))))
    ;; Typing is just typing - the open half of an auto-paired char (e.g.
    ;; either "[" of "[[") is never intercepted, so it lands here as a
    ;; completely ordinary, already-inserted keystroke. This reacts to that
    ;; afterward, splicing in the matching close-char as its own follow-up
    ;; edit - see textarea-keydown/auto-close-typed-pair!'s docstring for
    ;; why doing it here instead of intercepting the keydown is what fixes
    ;; the cursor bugs the old execCommand-based approach had.
    (textarea-keydown/auto-close-typed-pair! e uid target value update-fn)))


(defn textarea-click
  "If shift key is held when user clicks across multiple blocks, select the blocks."
  [e target-uid]
  ;; Plain deref, not rf/subscribe - :on-click below wires this as a
  ;; single imperative DOM handler prop, never a Reagent render pass -
  ;; see find-selected-items' own docstring.
  (let [app-db         @rf-db/app-db
        [target-uid _] (db/uid-and-embed-id target-uid)
        source-uid     (subs/editing-uid-value app-db)
        shift?         (.-shiftKey e)]
    (if (and shift?
             source-uid
             target-uid
             (not= source-uid target-uid))
      (find-selected-items app-db e source-uid target-uid)
      (rf/dispatch [::select-events/clear]))))


(defn global-mouseup
  "Detach global mouseup listener (self)."
  [_]
  (goog-events/unlisten js/document EventType.MOUSEUP global-mouseup)
  (rf/dispatch [:mouse-down/unset]))


(defn textarea-mouse-down
  "Attach global mouseup listener. Listener can't be local because user might let go of mousedown off of a block.
  See https://javascript.info/mouse-events-basics#events-order"
  [e _uid]
  (.. e stopPropagation)
  (when (false? (.. e -shiftKey))
    (rf/dispatch [:editing/target (.. e -target)])
    ;; Plain deref, not rf/subscribe - see textarea-click above.
    (let [mouse-down (subs/mouse-down-value @rf-db/app-db)]
      (when (false? mouse-down)
        (rf/dispatch [:mouse-down/set])
        (goog-events/listen js/document EventType.MOUSEUP global-mouseup)))))


(defn textarea-mouse-enter
  "When mouse-down, user is selecting multiple blocks with click+drag.
  Use same algorithm as shift-enter, only updating the source and target."
  [e target-uid]
  ;; Plain deref, not rf/subscribe - see textarea-click above.
  (let [app-db     @rf-db/app-db
        source-uid (subs/editing-uid-value app-db)
        mouse-down (subs/mouse-down-value app-db)]
    (when mouse-down
      (rf/dispatch [::select-events/clear])
      (find-selected-items app-db e source-uid target-uid))))


;; View

(defn block-editor
  "Actual string contents. Two elements, one for reading and one for writing.
  The CSS class is-editing is used for many things, such as block selection.
  Opacity is 0 when block is selected, so that the block is entirely blue, rather than darkened like normal editing.
  is-editing can be used for shift up/down, so it is used in both editing and selection."
  [block _state-hooks]
  (let [{:block/keys [uid]} block
        is-editing?            (rf/subscribe [:editing/is-editing uid])
        selected-items         (rf/subscribe [::select-subs/items])
        inline-search-type     (rf/subscribe [::inline-search.subs/type uid])
        caret-position         (r/atom nil)
        last-key-w-shift?      (r/atom nil)
        last-event             (r/atom nil)]
    (fn block-editor-render
      [block {:keys [save-fn read-value show-edit? placeholder style auto-focus? on-focus uncontrolled? aria-label enter-key-hint] :as state-hooks}]
      (let [{:block/keys [uid original-uid]} block
            editing? (or @show-edit?
                         @is-editing?
                         @inline-search-type)]
        [:<>
         [:> Content {:on-click (fn [e] (.. e stopPropagation) (rf/dispatch [:editing/uid uid]))}
          ;; NOTE: athens.autosize forces reflow, likely a performance bottle neck
          ;; When block is in editing mode or the editing DOM elements are rendered
          (when editing?
            [autosize/textarea
             (cond-> {:placeholder    (or placeholder "")
                      :class          ["block-input-textarea" (when (and (empty? @selected-items) @is-editing?) "is-editing")]
                      :style          style
                      :auto-focus     auto-focus?
                      :aria-label     (or aria-label "Block content")
                      ;; Phone keyboards: the hint names what this field's
                      ;; Enter does, so a field with its own enter-handler
                      ;; that does not break a line says so.
                      :enterKeyHint   (or enter-key-hint "enter")
                      :autoCapitalize "sentences"
                      :id             (str "editable-uid-" uid)
                      ;; Tab does something of this editor's own here, not
                      ;; indent: the editing bar disables those two buttons.
                      :data-custom-tab (when (:tab-handler state-hooks) true)
                      :on-focus       (fn [e]
                                        ;; Native focus is the ownership
                                        ;; boundary for keyboard input. Keep
                                        ;; re-frame's navigation/presence
                                        ;; state in lockstep with it before
                                        ;; the browser can deliver a keydown.
                                        (when-not @is-editing?
                                          (rf/dispatch-sync [:editing/uid uid]))
                                        (when on-focus (on-focus e)))
                      :on-change      (fn [e] (textarea-change e uid state-hooks))
                      :on-paste       (fn [e] (textarea-paste e uid state-hooks last-key-w-shift?))
                      :on-key-down    (fn [e] (textarea-keydown/textarea-key-down e uid state-hooks caret-position last-key-w-shift? last-event))
                      :on-blur        save-fn
                      :on-click       (fn [e] (textarea-click e uid))
                      :on-mouse-enter (fn [e] (textarea-mouse-enter e uid))
                      :on-mouse-down  (fn [e] (textarea-mouse-down e uid))}
               uncontrolled? (assoc :default-value @read-value)
               (not uncontrolled?) (assoc :value @read-value))])
          [parse-and-render @read-value (or original-uid uid)]]
         [autocomplete-search/inline-search-el block state-hooks last-event]
         [autocomplete-slash/slash-menu-el block state-hooks last-event]]))))
