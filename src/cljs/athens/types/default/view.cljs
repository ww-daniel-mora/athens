(ns athens.types.default.view
  "Default Block Type Renderer.
  A.k.a standard `:block/string` blocks"
  (:require
    ["/components/Icons/Icons"  :refer [PencilIcon]]
    ["@chakra-ui/react"         :refer [Box Button ButtonGroup IconButton Text]]
    [athens.common-db           :as common-db]
    [athens.db                  :as    db]
    [athens.editing             :as    editing]
    [athens.parse-renderer      :as    parser]
    [athens.reactive            :as    reactive]
    [athens.router              :as    router]
    [athens.types.core          :as    types]
    [athens.types.dispatcher    :as    dispatcher]
    [athens.types.query.shared  :as    query-shared]
    [athens.util                :as    util]
    [athens.views.blocks.editor :as    editor]
    [clojure.string             :as    str]
    [re-frame.core              :as    rf]
    [reagent.core               :as    r])
  (:import
    (goog.async
      Debouncer)))


(defn- block-breadcrumb-string
  [parents]
  (->> parents
       (map #(or (:node/title %)
                 (:block/string %)))
       (str/join " >\n")))


;; Indenting, outdenting and making a property move a block to another parent,
;; which replaces its editor. What the user was doing in the old one goes here,
;; for the new one in the same commit. An editor that mounts later, as when the
;; page is opened again, starts from the graph.
(defonce ^:private moved-draft (atom nil))


(defn- leave-draft!
  [uid textarea]
  (when (and textarea (identical? textarea (.-activeElement js/document)))
    (reset! moved-draft {:uid   uid
                         :value (.-value textarea)
                         :start (.-selectionStart textarea)
                         :end   (.-selectionEnd textarea)})
    (js/queueMicrotask #(reset! moved-draft nil))))


(defn- resume-draft!
  "Takes over focus, caret and text in the same commit that replaced the old
  editor, so no key arrives in between. Only if nothing else took the focus.

  `carry-fn` gets the text when it is not what `textarea` shows."
  [uid textarea carry-fn]
  (let [{:keys [value start end] :as draft} @moved-draft]
    (when (and textarea (= uid (:uid draft)))
      (reset! moved-draft nil)
      (when (identical? (.-body js/document) (.-activeElement js/document))
        (when (not= value (.-value textarea))
          (set! (.-value textarea) value)
          (carry-fn value))
        (.focus textarea)
        (.setSelectionRange textarea start end)))))


(defn- block-string-editor
  "The editor of a block's own string, shared by the outline and the zoomed-in
  block page. `hooks` adds what differs between the two."
  [block-data _hooks]
  (let [{:block/keys [uid
                      original-uid]} block-data
        ;; Native textarea input owns the live draft. Plain atoms mirror it
        ;; for command/save handlers without scheduling a Reagent render for
        ;; every character; a controlled ratom was able to replay the older
        ;; graph value between consecutive key events and lose characters.
        initial-value                (:block/string block-data "")
        local-value                  (atom initial-value)
        ;; Its own textarea. The block's uid does not say which one that is: a
        ;; block that is open in two places has two.
        own-textarea                 (atom nil)
        last-graph-value             (atom initial-value)
        ;; What was last sent to the graph from here. A change by someone else can
        ;; arrive before this one was rendered, and only the later is then seen.
        last-saved                   (atom initial-value)
        ;; Only text that was changed here and is not in the graph yet. After an
        ;; undo the draft is still the text from before it until the next
        ;; render, and saving that would take the undo back. A draft that a move
        ;; of the editor carried is in the graph; saving it again would land
        ;; after the next key's edit.
        save-changed!                (fn [source]
                                       (let [uid   (or original-uid uid)
                                             draft @local-value]
                                         (when-not (contains? #{@last-graph-value
                                                                (common-db/get-block-string @db/dsdb uid)}
                                                              draft)
                                           (reset! last-saved draft)
                                           (db/transact-state-for-uid uid draft source))))
        save-fn                      #(save-changed! :block-save)
        autosave-pending?            (atom false)
        autosave!                    (fn []
                                       (reset! autosave-pending? false)
                                       (save-changed! :autosave))
        autosaver                    (Debouncer. autosave! 2000)
        ;; Every change made here goes through this one, so none is left unsaved.
        update-fn                    (fn [string]
                                       (reset! local-value string)
                                       (reset! autosave-pending? true)
                                       (.fire autosaver))
        state-hooks                  {:save-fn        save-fn
                                      :update-fn      update-fn
                                      :read-value     local-value
                                      :element        own-textarea}]
    ;; A pending autosave must not outlive its editor. Converting a block
    ;; (slash command -> typed block or query) replaces the editor, and the
    ;; old one's timer would later write its stale draft over whatever had
    ;; been typed in the new one. So save now, while the draft is still the
    ;; newest text, and cancel the timer.
    (r/create-class
      {:display-name "block-string-editor"
       :component-did-mount
       (fn [_]
         (resume-draft! (:block/uid block-data) @own-textarea
                        ;; The editor that was replaced has saved it.
                        (fn [draft]
                          (reset! last-saved draft)
                          (update-fn draft))))
       :component-will-unmount
       (fn [_]
         (leave-draft! (:block/uid block-data) @own-textarea)
         (.stop autosaver)
         (when @autosave-pending?
           (autosave!)))
       :reagent-render
       (fn render-block
         [block hooks]
         (let [ident                 [:block/uid (or original-uid uid)]
               block-o               (reactive/get-reactive-block-document ident)
               {:block/keys [string
                             _refs]} (merge block-o block)]

           ;; Adopt a graph change only while the editor is clean. A local draft
           ;; that is neither the previous graph value nor saved is authoritative
           ;; until its own save lands; blindly resetting on every render was the
           ;; split-brain path that turned a typed "/todo" back into "/o".
           (let [previous-graph-value @last-graph-value]
             (when (not= previous-graph-value string)
               (reset! last-graph-value string)
               (when (contains? #{previous-graph-value @last-saved} @local-value)
                 (reset! local-value string)
                 ;; A mounted textarea does not follow its default value, and
                 ;; the next key would save what it still shows.
                 (when-let [node @own-textarea]
                   (when (not= (.-value node) string)
                     (set! (.-value node) string))))))

           ;; block-editor is a Form-2 component: Reagent skips re-invoking its
           ;; render fn when this component's own argv is = to last time's,
           ;; regardless of whether local-value/read-value (a plain, deliberately
           ;; non-reactive atom - see initial-value above) changed underneath it.
           ;; That's invisible for ordinary typing (block-editor's own on-change
           ;; handler drives the DOM directly), but an external graph change
           ;; landing here - undo/redo, or another user's concurrent edit -
           ;; updates local-value from outside block-editor's own render, so
           ;; Reagent needs a real argv change to notice. string is already the
           ;; correct, freshly-reactive value computed above; folding it into
           ;; the block map passed down costs nothing when it hasn't changed and
           ;; is exactly the signal Reagent's diff needs when it has.
           [editor/block-editor (assoc block :block/string string) (merge hooks state-hooks)]))})))


(defn zoomed-in-view-el
  [_this block-data callbacks]
  (let [show-edit-atom? (r/atom true)
        enter-handler   (fn [uid d-key-down]
                          (let [{:keys [start value]} d-key-down]
                            (editing/split-block! {:uid      uid
                                                   :value    value
                                                   :index    start
                                                   :relation :first})))]
    [block-string-editor block-data (merge callbacks
                                           {:show-edit?    show-edit-atom?
                                            :enter-handler enter-handler})]))


(defn inline-ref-view-el
  [_this block {:keys [from title]} ref-uid uid _callback _with-breadcrumb?]
  (let [parents   (reactive/get-reactive-parents-recursively [:block/uid ref-uid])
        bc-string (block-breadcrumb-string parents)]
    (if block
      [:> Button {:variant           "link"
                  :as                "a"
                  :title             (-> from
                                         (str/replace "]("
                                                      "]\n---\n(")
                                         (str/replace (str "((" ref-uid "))")
                                                      bc-string))
                  :class             "block-ref"
                  :display           "inline"
                  :color             "unset"
                  :whiteSpace        "unset"
                  :textAlign         "unset"
                  :minWidth          "0"
                  :fontSize          "inherit"
                  :fontWeight        "inherit"
                  :lineHeight        "inherit"
                  :marginInline      "-2px"
                  :paddingInline     "2px"
                  :borderBottomWidth "1px"
                  :borderBottomStyle "solid"
                  :borderBottomColor "ref.foreground"
                  :cursor            "alias"
                  :css                {"WebkitBoxDecorationBreak" "clone"
                                       :h1 {:marginBlock 0
                                            "&:not(:last-child)" {:paddingInlineEnd "0.35ch"}
                                            :fontSize "inherit"
                                            :display "inline-block"}
                                       :h2 {:marginBlock 0
                                            "&:not(:last-child)" {:paddingInlineEnd "0.35ch"}
                                            :fontSize "inherit"
                                            :display "inline-block"}
                                       :h3 {:marginBlock 0
                                            "&:not(:last-child)" {:paddingInlineEnd "0.35ch"}
                                            :fontSize "inherit"
                                            :display "inline-block"}
                                       :h4 {:marginBlock 0
                                            "&:not(:last-child)" {:paddingInlineEnd "0.35ch"}
                                            :fontSize "inherit"
                                            :display "inline-block"}
                                       :h5 {:marginBlock 0
                                            "&:not(:last-child)" {:paddingInlineEnd "0.35ch"}
                                            :fontSize "inherit"
                                            :display "inline-block"}
                                       :h6 {:marginBlock 0
                                            "&:not(:last-child)" {:paddingInlineEnd "0.35ch"}
                                            :fontSize "inherit"
                                            :display "inline-block"}
                                       :p {:display "inline-block"
                                           :marginBlock 0}}
                  :_hover            {:textDecoration    "none"
                                      :borderBottomColor "transparent"
                                      :bg                "ref.background"}
                  :onClick           (fn [e]
                                       (.. e stopPropagation)
                                       (router/navigate-uid ref-uid e))}
       (cond
         (= uid ref-uid)
         [parser/parse-and-render "{{SELF}}"]

         (not (str/blank? title))
         [parser/parse-and-render title ref-uid]

         :else
         [parser/parse-and-render (:block/string block) ref-uid])]
      from)))


(defn outline-view-el
  [_this block-data callbacks]
  [block-string-editor block-data callbacks])


(defn tranclusion-view-el
  [this block-el block-uid {:keys [transcluding-block-uid] :as _config} transclusion-scope]
  (let [supported-trans (types/supported-transclusion-scopes this)]
    (if-not (contains? supported-trans transclusion-scope)
      (throw (ex-info (str "Invalid transclusion scope: " (pr-str transclusion-scope)
                           ". Supported transclusion types: " (pr-str supported-trans))
                      {:supported-transclusion-scopes supported-trans
                       :provided-transclusion-scope   transclusion-scope}))
      (let [embed-id (random-uuid)
            block    (reactive/get-reactive-block-document [:block/uid block-uid])]
        [:> Box {:class    "block-embed"
                 :bg       "background.basement"
                 :flex     1
                 :pr       1
                 :position "relative"
                 :display  "flex"
                 :css       {"> .block-container" {:ml        0
                                                   :flex      1
                                                   :pr        "1.3rem"
                                                   "textarea" {:background "transparent"}}}}
         [:<>
          [:f> block-el
           (util/recursively-modify-block-for-embed block embed-id)
           {:linked-ref false}
           {:block-embed? true}]
          (when-not @(rf/subscribe [:editing/is-editing block-uid])
            [:> ButtonGroup {:height "2em" :size "xs" :flex "0 0 auto" :zIndex "5" :alignItems "center"}
             [:> IconButton {:aria-label "Edit block"
                             :on-click (fn [e]
                                         (.. e stopPropagation)
                                         (rf/dispatch [:editing/uid transcluding-block-uid]))}
              [:> PencilIcon]]])]]))))


(defn- card-view-el
  "Generic fallback card content - title, then every visible property as
  a plain \"key: value\" line. No property-type awareness: this is the
  right default for entity types nobody's designed a card for yet (see
  athens.types.user-types.view's card-view for a typed block's). :hide-property omits a property that's
  already communicated another way by the caller (e.g. a kanban board's
  own group-by column)."
  [uid {:keys [hide-property]}]
  (let [card  (-> (reactive/get-reactive-block-document [:block/uid uid])
                  query-shared/block-to-flat-map)
        title (or (get card ":block/string") "Untitled")]
    [:<>
     [:> Text {:fontWeight "medium" :lineHeight "short"} title]
     (for [[k v] (query-shared/visible-properties card hide-property)]
       ;; v is a raw property string - a ((block-ref)) or [[page-ref]],
       ;; not necessarily plain text.
       ;; Deliberately query-shared/resolve-property-label, not this
       ;; file's own parser/parse-to-text (used by text-view below) -
       ;; parse-to-text re-serializes a resolved ref back into literal
       ;; "((resolved title))" text, which is wrong for a plain label.
       ^{:key k} [:> Text {:fontSize "xs" :color "foreground.secondary"}
                  (str (str/replace k #"^:" "") ": " (query-shared/resolve-property-label v))])]))


(defrecord DefaultBlockRenderer
  [linked-ref-data]

  types/BlockTypeProtocol

  (text-view
    [_this {:block/keys [string]} {:keys [_from title]}]
    (if (not (str/blank? title))
      (parser/parse-to-text title)
      (parser/parse-to-text string)))


  (inline-ref-view
    [_this block attr ref-uid uid _callback _with-breadcrumb?]
    [inline-ref-view-el _this block attr ref-uid uid _callback _with-breadcrumb?])


  (outline-view
    [_this block-data callbacks]
    [outline-view-el _this block-data callbacks])


  (supported-transclusion-scopes
    [_this]
    #{:embed})


  (transclusion-view
    [this block-el block-uid callback transclusion-scope]
    [tranclusion-view-el this block-el block-uid callback transclusion-scope])


  (zoomed-in-view
    [_this block-data callbacks]
    [zoomed-in-view-el _this block-data callbacks])


  (supported-breadcrumb-styles
    [_this]
    #{:string})


  (breadcrumbs-view
    [_this _block-data _callbacks _breadcrumb-style])


  (card-view
    [_this uid context]
    [card-view-el uid context]))


(defmethod dispatcher/block-type->protocol :default [_k args-map]
  (DefaultBlockRenderer. (:linked-ref-data args-map)))
